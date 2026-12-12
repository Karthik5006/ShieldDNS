package app.shielddns;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Battery-saving in-memory LRU DNS Response Cache.
 * Answers repeated app DNS lookups in <0.2ms from RAM without waking the Wi-Fi/5G radio
 * or performing a TLS/DoH handshake. Rewrites the 2-byte DNS Transaction ID on every hit.
 */
public final class DnsCache {

    private static final int MAX_ENTRIES = 1024;
    private static final long MIN_TTL_MS = 60_000L;      // 1 minute
    private static final long MAX_TTL_MS = 3_600_000L;   // 1 hour
    private static final long DEFAULT_TTL_MS = 300_000L; // 5 minutes

    private static final class Entry {
        final byte[] responsePayload;
        final long expiresAtMs;

        Entry(byte[] responsePayload, long expiresAtMs) {
            this.responsePayload = responsePayload;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private final LinkedHashMap<String, Entry> map = new LinkedHashMap<String, Entry>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, DnsCache.Entry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    public synchronized byte[] get(String key, byte txIdHi, byte txIdLo) {
        if (key == null || key.isEmpty()) return null;
        Entry e = map.get(key);
        if (e == null) return null;
        if (System.currentTimeMillis() > e.expiresAtMs) {
            map.remove(key);
            return null;
        }
        byte[] copy = new byte[e.responsePayload.length];
        System.arraycopy(e.responsePayload, 0, copy, 0, e.responsePayload.length);
        if (copy.length >= 2) {
            copy[0] = txIdHi;
            copy[1] = txIdLo;
        }
        return copy;
    }

    public synchronized void put(String key, byte[] dnsResponse) {
        if (key == null || key.isEmpty() || dnsResponse == null || dnsResponse.length < 12) return;
        // Only cache NOERROR (0) responses with at least 1 answer
        int rcode = dnsResponse[3] & 0x0F;
        int ancount = ((dnsResponse[6] & 0xFF) << 8) | (dnsResponse[7] & 0xFF);
        if (rcode != 0 || ancount <= 0) return;

        long ttlMs = extractMinTtlMs(dnsResponse);
        byte[] copy = new byte[dnsResponse.length];
        System.arraycopy(dnsResponse, 0, copy, 0, dnsResponse.length);
        map.put(key, new Entry(copy, System.currentTimeMillis() + ttlMs));
    }

    public synchronized void clear() {
        map.clear();
    }

    public synchronized int size() {
        return map.size();
    }

    public static String makeCacheKey(String domain, byte[] dnsQuery) {
        if (domain == null || domain.isEmpty() || dnsQuery == null || dnsQuery.length < 16) return "";
        int qtype = extractQType(dnsQuery);
        return domain + "|" + qtype;
    }

    private static int extractQType(byte[] dns) {
        int pos = 12;
        while (pos < dns.length) {
            int len = dns[pos] & 0xFF;
            if (len == 0) {
                pos++;
                break;
            }
            if ((len & 0xC0) != 0) {
                pos += 2;
                break;
            }
            pos += 1 + len;
        }
        if (pos + 2 <= dns.length) {
            return ((dns[pos] & 0xFF) << 8) | (dns[pos + 1] & 0xFF);
        }
        return 1;
    }

    private static long extractMinTtlMs(byte[] dns) {
        try {
            // Skip question section
            int pos = 12;
            while (pos < dns.length) {
                int len = dns[pos] & 0xFF;
                if (len == 0) {
                    pos++;
                    break;
                }
                if ((len & 0xC0) != 0) {
                    pos += 2;
                    break;
                }
                pos += 1 + len;
            }
            pos += 4; // QTYPE + QCLASS

            // First answer record
            if (pos < dns.length) {
                if ((dns[pos] & 0xC0) == 0xC0) {
                    pos += 2;
                } else {
                    while (pos < dns.length && dns[pos] != 0) {
                        pos += 1 + (dns[pos] & 0xFF);
                    }
                    pos++;
                }
                // TYPE(2) + CLASS(2) + TTL(4)
                if (pos + 8 <= dns.length) {
                    long ttlSec = ((dns[pos + 4] & 0xFFL) << 24)
                            | ((dns[pos + 5] & 0xFFL) << 16)
                            | ((dns[pos + 6] & 0xFFL) << 8)
                            | (dns[pos + 7] & 0xFFL);
                    long ms = ttlSec * 1000L;
                    return Math.max(MIN_TTL_MS, Math.min(MAX_TTL_MS, ms));
                }
            }
        } catch (Exception ignored) {}
        return DEFAULT_TTL_MS;
    }
}
