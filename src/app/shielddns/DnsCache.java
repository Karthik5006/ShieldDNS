package app.shielddns;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Arrays;

/** LRU of successful DNS responses. Each hit gets a fresh transaction ID and aged TTLs. */
public final class DnsCache {
    private static final int MAX_ENTRIES = 1024;
    private static final int MAX_SECONDS = 3600;
    private static final class CachedAnswer {
        final byte[] payload;
        final int[] offsets;
        final long created = System.nanoTime();
        final int lifetime;
        CachedAnswer(byte[] bytes, int[] offsets, int lifetime) {
            payload = bytes.clone();
            this.offsets = offsets;
            this.lifetime = lifetime;
        }
    }
    private final LinkedHashMap<String,CachedAnswer> map =
            new LinkedHashMap<String,CachedAnswer>(256,0.75f,true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String,CachedAnswer> e) {
                    return size() > MAX_ENTRIES;
                }
            };

    public synchronized byte[] get(String key, byte hi, byte lo) {
        CachedAnswer entry = map.get(key);
        if (entry == null) return null;
        long age = (System.nanoTime()-entry.created)/1_000_000_000L;
        if (age >= entry.lifetime) {
            map.remove(key);
            return null;
        }
        byte[] result = entry.payload.clone();
        result[0] = hi;
        result[1] = lo;
        for (int p : entry.offsets) {
            long ttl = ttl(result,p)-age;
            for (int i=3;i>=0;i--) {
                result[p+i]=(byte)ttl;
                ttl >>>= 8;
            }
        }
        return result;
    }

    private static int u16(byte[] data,int p) {
        return ((data[p]&255)<<8) | (data[p+1]&255);
    }

    private static long ttl(byte[] data,int p) {
        return ((long)u16(data,p)<<16) | u16(data,p+2);
    }

    private static int afterName(byte[] data,int p) {
        while (p < data.length) {
            int len = data[p++]&255;
            if (len == 0) return p;
            if ((len&192)==192 && p<data.length) return p+1;
            if (len>63) return -1;
            p += len;
        }
        return -1;
    }

    public synchronized void put(String key, byte[] data) {
        if (key==null || key.isEmpty() || data==null || data.length<12) return;
        map.remove(key);
        if ((data[2]&0x82)!=0x80 || (data[3]&15)!=0 || u16(data,4)!=1 || u16(data,6)==0) return;
        int count = u16(data,6)+u16(data,8)+u16(data,10);
        if (count>data.length/11) return;
        int[] offsets = new int[count];
        int n=0, lifetime=MAX_SECONDS;
        int pos = afterName(data,12);
        if (pos<0) return;
        pos+=4;
        for (int i=0;i<count;i++) {
            int header = afterName(data,pos);
            if (header<0 || header+10>data.length) return;
            pos = header+10+u16(data,header+8);
            if (pos>data.length) return;
            if (u16(data,header)==41) continue; // OPT holds flags instead of a TTL.
            long seconds=ttl(data,header+4);
            if (seconds==0 || seconds>Integer.MAX_VALUE) return;
            lifetime=Math.min(lifetime,(int)seconds);
            offsets[n++]=header+4;
        }
        if (n>0) map.put(key,new CachedAnswer(data,Arrays.copyOf(offsets,n),lifetime));
    }

    public synchronized void clear() { map.clear(); }
    public synchronized int size() { return map.size(); }

    public static String makeCacheKey(String domain, byte[] query) {
        if (domain==null || domain.isEmpty() || query==null || query.length<17) return "";
        // Match flags, question, class and EDNS options, ignoring only the transaction ID.
        return domain+"|"+new String(query,2,query.length-2,java.nio.charset.StandardCharsets.ISO_8859_1);
    }
}
