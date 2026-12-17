package app.shielddns;

import java.util.Arrays;
import java.util.HexFormat;

public class DnsTest {
    public static void main(String[] args) {
        var hex = HexFormat.of();
        String question = "074578616d706c6503636f6d0000010001";
        byte[] query = hex.parseHex("123401000001000000000000" + question);
        assert "example.com".equals(DnsPacketCodec.extractQueryDomain(query));
        byte[] expected = hex.parseHex("123481830001000000000000" + question);
        assert Arrays.equals(expected, DnsPacketCodec.buildBlockedDnsResponse(query));
        assert DnsPacketCodec.extractQueryDomain(new byte[3]).isEmpty();
        assert DnsPacketCodec.buildBlockedDnsResponse(new byte[3]).length == 0;
        String key = DnsCache.makeCacheKey("example.com", query);
        byte[] ipv6 = query.clone();
        ipv6[ipv6.length - 3] = 28;
        assert !key.equals(DnsCache.makeCacheKey("example.com", ipv6));
        DnsCache cache = new DnsCache();
        byte[] answer = hex.parseHex("123481800001000100000000" + question
                + "c00c000100010000003c0004c0000201");
        cache.put(key, answer);
        byte[] hit = cache.get(key, (byte) 5, (byte) 6);
        assert hit != null && hit[0] == 5 && hit[1] == 6;
        assert answer[0] == 0x12 && answer[1] == 0x34;
        cache.clear();
        assert cache.get(key, (byte) 5, (byte) 6) == null;
        byte[] zeroTtl = answer.clone();
        zeroTtl[zeroTtl.length-7] = 0;
        cache.put(key,zeroTtl);
        assert cache.size() == 0;
        byte[] multiple = hex.parseHex("123481800001000200000000" + question
                + "c00c000100010000003c0004c0000201c00c00010001000000000004c0000202");
        cache.put(key,multiple);
        assert cache.size()==0;
        cache.put(key, Arrays.copyOf(answer,answer.length-1));
        assert cache.size()==0;
        byte[] classChange = query.clone();
        classChange[classChange.length-1]=3;
        assert !key.equals(DnsCache.makeCacheKey("example.com",classChange));
        assert InputChecks.ipv4("1.1.1.1") && !InputChecks.ipv4("256.1.2.3");
        assert !InputChecks.ipv4("1.2.3") && !InputChecks.ipv4("01.01.01.01");
        assert InputChecks.https("https://dns.example.com/dns-query");
        assert !InputChecks.https("https://") && !InputChecks.https("http://dns.example.com");
        assert InputChecks.domain("https://Example.COM./path?q=1").equals("example.com");
        assert InputChecks.domain("bad name").isEmpty() && InputChecks.domain("example..com").isEmpty();
        assert InputChecks.domain("com").isEmpty() && InputChecks.domain("127.0.0.1").isEmpty();
        var allowed = java.util.Set.of("example.com","ok.ads.example.com");
        var blocked = java.util.Set.of("ads.example.com");
        assert DomainRules.lookup("img.ads.example.com",allowed,blocked);
        assert !DomainRules.lookup("ok.ads.example.com",allowed,blocked);
        assert !DomainRules.lookup("www.example.com",allowed,blocked);
        assert DomainRules.lookup("anotherexample.com",allowed,blocked)==null;
        System.out.println("DNS, cache, resolver and rule checks passed");
    }
}
