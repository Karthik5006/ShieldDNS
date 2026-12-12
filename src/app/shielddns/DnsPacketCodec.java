package app.shielddns;

/**
 * Low-level IPv4 + UDP + DNS packet parser and response builder
 * for zero-root Android VpnService local DNS interception.
 */
public final class DnsPacketCodec {

    public static final class ParsedDnsPacket {
        public final int ipHeaderLen;
        public final byte[] srcIp;
        public final byte[] dstIp;
        public final int srcPort;
        public final int dstPort;
        public final byte[] dnsPayload;
        public final String queryDomain;

        public ParsedDnsPacket(
                int ipHeaderLen, byte[] srcIp, byte[] dstIp,
                int srcPort, int dstPort, byte[] dnsPayload, String queryDomain) {
            this.ipHeaderLen = ipHeaderLen;
            this.srcIp = srcIp;
            this.dstIp = dstIp;
            this.srcPort = srcPort;
            this.dstPort = dstPort;
            this.dnsPayload = dnsPayload;
            this.queryDomain = queryDomain;
        }
    }

    private DnsPacketCodec() {}

    public static ParsedDnsPacket parseIpv4UdpDns(byte[] packet, int length) {
        if (packet == null || length < 28) return null;
        int version = (packet[0] >> 4) & 0x0F;
        if (version != 4) return null;

        int ihl = (packet[0] & 0x0F) * 4;
        if (ihl < 20 || length < ihl + 8) return null;

        int protocol = packet[9] & 0xFF;
        if (protocol != 17) return null; // UDP only

        int udpOffset = ihl;
        int srcPort = ((packet[udpOffset] & 0xFF) << 8) | (packet[udpOffset + 1] & 0xFF);
        int dstPort = ((packet[udpOffset + 2] & 0xFF) << 8) | (packet[udpOffset + 3] & 0xFF);
        int udpLen = ((packet[udpOffset + 4] & 0xFF) << 8) | (packet[udpOffset + 5] & 0xFF);

        if (dstPort != 53) return null;
        int dnsOffset = udpOffset + 8;
        int dnsLen = Math.min(length - dnsOffset, Math.max(0, udpLen - 8));
        if (dnsLen < 12) return null;

        byte[] srcIp = new byte[]{packet[12], packet[13], packet[14], packet[15]};
        byte[] dstIp = new byte[]{packet[16], packet[17], packet[18], packet[19]};
        byte[] dnsPayload = new byte[dnsLen];
        System.arraycopy(packet, dnsOffset, dnsPayload, 0, dnsLen);

        String domain = extractQueryDomain(dnsPayload);
        return new ParsedDnsPacket(ihl, srcIp, dstIp, srcPort, dstPort, dnsPayload, domain);
    }

    public static String extractQueryDomain(byte[] dns) {
        if (dns == null || dns.length < 13) return "";
        int pos = 12;
        StringBuilder sb = new StringBuilder();
        int safety = 0;
        while (pos < dns.length && safety++ < 64) {
            int labelLen = dns[pos] & 0xFF;
            if (labelLen == 0) break;
            if ((labelLen & 0xC0) != 0) break; // pointer not expected in first question
            pos++;
            if (pos + labelLen > dns.length) break;
            if (sb.length() > 0) sb.append('.');
            for (int i = 0; i < labelLen; i++) {
                sb.append((char) (dns[pos + i] & 0xFF));
            }
            pos += labelLen;
        }
        return sb.toString().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Synthesizes an instant RFC-compliant NXDOMAIN response preserving the Question section.
     */
    public static byte[] buildBlockedDnsResponse(byte[] query) {
        if (query == null || query.length < 12) return new byte[0];
        // Locate end of first question (QNAME + QTYPE(2) + QCLASS(2))
        int pos = 12;
        while (pos < query.length) {
            int len = query[pos] & 0xFF;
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
        int endOfQuestion = Math.min(query.length, pos + 4);
        byte[] resp = new byte[endOfQuestion];
        System.arraycopy(query, 0, resp, 0, endOfQuestion);

        // Flags: QR=1 (0x80), keep RD bit from query[2], RA=1 (0x80), RCODE=3 (NXDOMAIN)
        resp[2] = (byte) (0x80 | (query[2] & 0x01));
        resp[3] = (byte) 0x83;
        // QDCOUNT = 1, ANCOUNT = 0, NSCOUNT = 0, ARCOUNT = 0
        resp[4] = 0;
        resp[5] = 1;
        resp[6] = 0;
        resp[7] = 0;
        resp[8] = 0;
        resp[9] = 0;
        resp[10] = 0;
        resp[11] = 0;
        return resp;
    }

    /**
     * Wraps a raw DNS response into a valid IPv4 + UDP packet addressed back to the original requester.
     */
    public static byte[] buildIpv4UdpResponse(ParsedDnsPacket req, byte[] dnsResp) {
        int ipHeaderLen = 20;
        int udpLen = 8 + dnsResp.length;
        int totalLen = ipHeaderLen + udpLen;
        byte[] pkt = new byte[totalLen];

        // IPv4 Header
        pkt[0] = 0x45; // Version 4, IHL 5 (20 bytes)
        pkt[1] = 0x00; // DSCP/ECN
        pkt[2] = (byte) ((totalLen >> 8) & 0xFF);
        pkt[3] = (byte) (totalLen & 0xFF);
        pkt[4] = 0x00; // Identification
        pkt[5] = 0x00;
        pkt[6] = 0x40; // Don't Fragment
        pkt[7] = 0x00;
        pkt[8] = 64;   // TTL
        pkt[9] = 17;   // Protocol: UDP
        pkt[10] = 0;   // Checksum placeholder
        pkt[11] = 0;

        // Swap src and dst IP
        System.arraycopy(req.dstIp, 0, pkt, 12, 4);
        System.arraycopy(req.srcIp, 0, pkt, 16, 4);

        // Compute IPv4 header checksum
        int ipCsum = computeChecksum(pkt, 0, ipHeaderLen);
        pkt[10] = (byte) ((ipCsum >> 8) & 0xFF);
        pkt[11] = (byte) (ipCsum & 0xFF);

        // UDP Header (swap src and dst ports)
        pkt[20] = (byte) ((req.dstPort >> 8) & 0xFF);
        pkt[21] = (byte) (req.dstPort & 0xFF);
        pkt[22] = (byte) ((req.srcPort >> 8) & 0xFF);
        pkt[23] = (byte) (req.srcPort & 0xFF);
        pkt[24] = (byte) ((udpLen >> 8) & 0xFF);
        pkt[25] = (byte) (udpLen & 0xFF);
        pkt[26] = 0; // UDP checksum optional in IPv4 (we compute exact below)
        pkt[27] = 0;

        System.arraycopy(dnsResp, 0, pkt, 28, dnsResp.length);

        // Compute exact IPv4 UDP checksum with pseudo-header
        int udpCsum = computeUdpChecksum(pkt, req.dstIp, req.srcIp, 20, udpLen);
        pkt[26] = (byte) ((udpCsum >> 8) & 0xFF);
        pkt[27] = (byte) (udpCsum & 0xFF);

        return pkt;
    }

    private static int computeChecksum(byte[] buf, int offset, int length) {
        long sum = 0;
        int i = offset;
        int end = offset + length;
        while (i + 1 < end) {
            sum += ((buf[i] & 0xFF) << 8) | (buf[i + 1] & 0xFF);
            i += 2;
        }
        if (i < end) {
            sum += (buf[i] & 0xFF) << 8;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        return (~((int) sum)) & 0xFFFF;
    }

    private static int computeUdpChecksum(byte[] pkt, byte[] srcIp, byte[] dstIp, int udpOffset, int udpLen) {
        long sum = 0;
        // IPv4 pseudo-header
        sum += ((srcIp[0] & 0xFF) << 8) | (srcIp[1] & 0xFF);
        sum += ((srcIp[2] & 0xFF) << 8) | (srcIp[3] & 0xFF);
        sum += ((dstIp[0] & 0xFF) << 8) | (dstIp[1] & 0xFF);
        sum += ((dstIp[2] & 0xFF) << 8) | (dstIp[3] & 0xFF);
        sum += 17; // Protocol UDP
        sum += udpLen;

        // UDP header + payload
        int i = udpOffset;
        int end = udpOffset + udpLen;
        while (i + 1 < end) {
            sum += ((pkt[i] & 0xFF) << 8) | (pkt[i + 1] & 0xFF);
            i += 2;
        }
        if (i < end) {
            sum += (pkt[i] & 0xFF) << 8;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        int res = (~((int) sum)) & 0xFFFF;
        return (res == 0) ? 0xFFFF : res;
    }
}
