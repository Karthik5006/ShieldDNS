package app.shielddns;

/**
 * Low-level IPv4 + IPv6 UDP DNS packet parser and response builder
 * for zero-root Android VpnService local DNS interception.
 */
public final class DnsPacketCodec {

    public static final class ParsedDnsPacket {
        public final int ipVersion; // 4 or 6
        public final int ipHeaderLen;
        public final byte[] srcIp;
        public final byte[] dstIp;
        public final int srcPort;
        public final int dstPort;
        public final byte[] dnsPayload;
        public final String queryDomain;

        public ParsedDnsPacket(
                int ipVersion, int ipHeaderLen, byte[] srcIp, byte[] dstIp,
                int srcPort, int dstPort, byte[] dnsPayload, String queryDomain) {
            this.ipVersion = ipVersion;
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

    public static ParsedDnsPacket parseUdpDns(byte[] packet, int length) {
        if (packet == null || length > packet.length || length < 28) return null;
        int version = (packet[0] >> 4) & 0x0F;
        if (version == 4) return parseIpv4UdpDns(packet, length);
        if (version == 6) return parseIpv6UdpDns(packet, length);
        return null;
    }

    public static ParsedDnsPacket parseIpv4UdpDns(byte[] packet, int length) {
        if (packet == null || length > packet.length || length < 28) return null;
        int version = (packet[0] >> 4) & 0x0F;
        if (version != 4) return null;

        int ihl = (packet[0] & 0x0F) * 4;
        if (ihl < 20 || length < ihl + 8) return null;

        int protocol = packet[9] & 0xFF;
        if (protocol != 17 || (packet[6]&0x3f)!=0 || packet[7]!=0) return null; // UDP only

        int udpOffset = ihl;
        int srcPort = ((packet[udpOffset] & 0xFF) << 8) | (packet[udpOffset + 1] & 0xFF);
        int dstPort = ((packet[udpOffset + 2] & 0xFF) << 8) | (packet[udpOffset + 3] & 0xFF);
        int udpLen = ((packet[udpOffset + 4] & 0xFF) << 8) | (packet[udpOffset + 5] & 0xFF);

        if (dstPort != 53) return null;
        int dnsOffset = udpOffset + 8;
        if (udpLen != length - udpOffset) return null;
        int dnsLen = udpLen - 8;
        if (dnsLen < 12) return null;

        byte[] srcIp = new byte[]{packet[12], packet[13], packet[14], packet[15]};
        byte[] dstIp = new byte[]{packet[16], packet[17], packet[18], packet[19]};
        byte[] dnsPayload = new byte[dnsLen];
        System.arraycopy(packet, dnsOffset, dnsPayload, 0, dnsLen);

        if ((dnsPayload[2]&128)!=0 || DnsAnswer.questionEnd(dnsPayload)<0) return null;
        String domain = extractQueryDomain(dnsPayload);
        return new ParsedDnsPacket(4, ihl, srcIp, dstIp, srcPort, dstPort, dnsPayload, domain);
    }

    private static ParsedDnsPacket parseIpv6UdpDns(byte[] packet, int length) {
        if (length < 48) return null;
        int nextHeader = packet[6] & 0xFF;
        if (nextHeader != 17) return null; // UDP only

        int udpOffset = 40;
        int srcPort = ((packet[udpOffset] & 0xFF) << 8) | (packet[udpOffset + 1] & 0xFF);
        int dstPort = ((packet[udpOffset + 2] & 0xFF) << 8) | (packet[udpOffset + 3] & 0xFF);
        int udpLen = ((packet[udpOffset + 4] & 0xFF) << 8) | (packet[udpOffset + 5] & 0xFF);

        if (dstPort != 53) return null;
        int dnsOffset = udpOffset + 8;
        if (udpLen != length - udpOffset) return null;
        int dnsLen = udpLen - 8;
        if (dnsLen < 12) return null;

        byte[] srcIp = new byte[16];
        byte[] dstIp = new byte[16];
        System.arraycopy(packet, 8, srcIp, 0, 16);
        System.arraycopy(packet, 24, dstIp, 0, 16);

        byte[] dnsPayload = new byte[dnsLen];
        System.arraycopy(packet, dnsOffset, dnsPayload, 0, dnsLen);

        if ((dnsPayload[2]&128)!=0 || DnsAnswer.questionEnd(dnsPayload)<0) return null;
        String domain = extractQueryDomain(dnsPayload);
        return new ParsedDnsPacket(6, 40, srcIp, dstIp, srcPort, dstPort, dnsPayload, domain);
    }

    public static String extractQueryDomain(byte[] dns) {
        if (dns == null || dns.length < 13) return "";
        int pos = 12;
        StringBuilder sb = new StringBuilder();
        int safety = 0;
        while (pos < dns.length && safety++ < 128) {
            int labelLen = dns[pos] & 0xFF;
            if (labelLen == 0) break;
            if ((labelLen & 0xC0) != 0) break;
            pos++;
            if (pos + labelLen > dns.length) break;
            if (sb.length() > 0) sb.append('.');
            for (int i = 0; i < labelLen; i++) {
                sb.append((char) (dns[pos + i] & 0xFF));
            }
            pos += labelLen;
        }
        return sb.toString().toLowerCase();
    }

    public static byte[] buildBlockedDnsResponse(byte[] query) {
        if (query == null || query.length < 12) return new byte[0];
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

        resp[2] = (byte) (0x80 | (query[2] & 0x01));
        resp[3] = (byte) 0x83;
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

    public static byte[] buildUdpResponse(ParsedDnsPacket req, byte[] dnsResp) {
        return req.ipVersion == 6
                ? buildIpv6UdpResponse(req, dnsResp)
                : buildIpv4UdpResponse(req, dnsResp);
    }

    public static byte[] buildIpv4UdpResponse(ParsedDnsPacket req, byte[] dnsResp) {
        int ipHeaderLen = 20;
        int udpLen = 8 + dnsResp.length;
        int totalLen = ipHeaderLen + udpLen;
        byte[] pkt = new byte[totalLen];

        pkt[0] = 0x45;
        pkt[1] = 0x00;
        pkt[2] = (byte) ((totalLen >> 8) & 0xFF);
        pkt[3] = (byte) (totalLen & 0xFF);
        pkt[4] = 0x00;
        pkt[5] = 0x00;
        pkt[6] = 0x40;
        pkt[7] = 0x00;
        pkt[8] = 64;
        pkt[9] = 17;
        pkt[10] = 0;
        pkt[11] = 0;

        System.arraycopy(req.dstIp, 0, pkt, 12, 4);
        System.arraycopy(req.srcIp, 0, pkt, 16, 4);

        int ipCsum = computeChecksum(pkt, 0, ipHeaderLen);
        pkt[10] = (byte) ((ipCsum >> 8) & 0xFF);
        pkt[11] = (byte) (ipCsum & 0xFF);

        pkt[20] = (byte) ((req.dstPort >> 8) & 0xFF);
        pkt[21] = (byte) (req.dstPort & 0xFF);
        pkt[22] = (byte) ((req.srcPort >> 8) & 0xFF);
        pkt[23] = (byte) (req.srcPort & 0xFF);
        pkt[24] = (byte) ((udpLen >> 8) & 0xFF);
        pkt[25] = (byte) (udpLen & 0xFF);
        pkt[26] = 0;
        pkt[27] = 0;

        System.arraycopy(dnsResp, 0, pkt, 28, dnsResp.length);

        int udpCsum = computeUdpChecksum(pkt, req.dstIp, req.srcIp, 20, udpLen);
        pkt[26] = (byte) ((udpCsum >> 8) & 0xFF);
        pkt[27] = (byte) (udpCsum & 0xFF);
        return pkt;
    }

    public static byte[] buildIpv6UdpResponse(ParsedDnsPacket req, byte[] dnsResp) {
        int ipHeaderLen = 40;
        int udpLen = 8 + dnsResp.length;
        int totalLen = ipHeaderLen + udpLen;
        byte[] pkt = new byte[totalLen];

        // IPv6 Header: Version=6, Traffic Class=0, Flow Label=0
        pkt[0] = 0x60;
        pkt[1] = 0x00;
        pkt[2] = 0x00;
        pkt[3] = 0x00;
        // Payload Length
        pkt[4] = (byte) ((udpLen >> 8) & 0xFF);
        pkt[5] = (byte) (udpLen & 0xFF);
        // Next Header = UDP (17), Hop Limit = 64
        pkt[6] = 17;
        pkt[7] = 64;

        // Swap src and dst IPv6 addresses (16 bytes each)
        System.arraycopy(req.dstIp, 0, pkt, 8, 16);
        System.arraycopy(req.srcIp, 0, pkt, 24, 16);

        // UDP Header
        pkt[40] = (byte) ((req.dstPort >> 8) & 0xFF);
        pkt[41] = (byte) (req.dstPort & 0xFF);
        pkt[42] = (byte) ((req.srcPort >> 8) & 0xFF);
        pkt[43] = (byte) (req.srcPort & 0xFF);
        pkt[44] = (byte) ((udpLen >> 8) & 0xFF);
        pkt[45] = (byte) (udpLen & 0xFF);
        pkt[46] = 0;
        pkt[47] = 0;

        System.arraycopy(dnsResp, 0, pkt, 48, dnsResp.length);

        int udpCsum = computeUdpChecksum(pkt, req.dstIp, req.srcIp, 40, udpLen);
        pkt[46] = (byte) ((udpCsum >> 8) & 0xFF);
        pkt[47] = (byte) (udpCsum & 0xFF);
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
        // Works for both IPv4 (4-byte) and IPv6 (16-byte) pseudo-headers
        for (int j = 0; j < srcIp.length; j += 2) {
            sum += ((srcIp[j] & 0xFF) << 8) | (srcIp[j + 1] & 0xFF);
        }
        for (int j = 0; j < dstIp.length; j += 2) {
            sum += ((dstIp[j] & 0xFF) << 8) | (dstIp[j + 1] & 0xFF);
        }
        sum += 17; // Protocol UDP
        sum += udpLen;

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
