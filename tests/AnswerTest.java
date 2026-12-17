package app.shielddns;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.Random;

public class AnswerTest {
    private static final HexFormat HEX=HexFormat.of();
    private static final String QUESTION="03777777076578616d706c6503636f6d0000010001";
    private static final byte[] QUERY=HEX.parseHex("7f0101000001000000000000"+QUESTION);

    private static byte[] answer(String count, String records) {
        return HEX.parseHex("7f0181800001"+count+"00000000"+QUESTION+records);
    }

    public static void main(String[] args) {
        // www.example.com -> ad.example.com -> doubleclick.net
        String first="c00c000500010000003c0005026164c010";
        String second="026164c010000500010000003c00110b646f75626c65636c69636b036e657400";
        byte[] aliases=answer("0002",first+second);
        DnsAnswer checked=DnsAnswer.inspect(QUERY,aliases);
        assert checked.hasAliases();
        assert "doubleclick.net".equals(checked.blockedAlias("www.example.com",
            h -> DomainCatalog.classify(h)==DomainCatalog.Kind.AD));
        assert checked.blockedAlias("unrelated.example.com",h->true)==null;
        assert checked.blockedAlias("www.example.com",h->false)==null;
        assert DnsAnswer.inspect(QUERY,answer("0001",second)).blockedAlias("www.example.com",h->true)==null;
        assert DnsAnswer.inspect(QUERY,answer("0001","c00c00050001000000000002c02d"))==null;
        for (int i=0;i<aliases.length;i++) assert DnsAnswer.inspect(QUERY,Arrays.copyOf(aliases,i))==null;
        for (int index : new int[]{0,1,5,13,30,32}) {
            byte[] other=aliases.clone();
            other[index]^=1;
            assert DnsAnswer.inspect(QUERY,other)==null;
        }
        assert DnsAnswer.inspect(QUERY,answer("0001","c00c0001000100000020000400000000")).sinkhole();
        assert DnsAnswer.inspect(QUERY,answer("0001","c00c001c0001000000200010"+"00".repeat(16))).sinkhole();
        assert !DnsAnswer.inspect(QUERY,answer("0001","c00c00010001000000200004c0000201")).sinkhole();
        assert !DnsAnswer.inspect(QUERY,DnsPacketCodec.buildBlockedDnsResponse(QUERY)).sinkhole();
        assert DomainRules.dedicatedXrayHost("eu.xray.primevideo.com");
        assert !DomainRules.dedicatedXrayHost("xray.amazon.com.example.org");
        assert !DomainRules.dedicatedXrayHost("atv-ps.amazon.com");

        for(int v : new int[]{4,6}) {
            int offset=v==4 ? 20 : 40;
            byte[] packet=new byte[offset+8+QUERY.length];
            packet[0]=(byte)(v==4 ? 0x45 : 0x60);
            packet[v==4 ? 9 : 6]=17;
            packet[v==4 ? 3 : 5]=(byte)(v==4 ? packet.length : packet.length-40);
            packet[offset]=55;
            packet[offset+3]=53;
            packet[offset+5]=(byte)(QUERY.length+8);
            System.arraycopy(QUERY,0,packet,offset+8,QUERY.length);
            var req=DnsPacketCodec.parseUdpDns(packet,packet.length);
            assert req.ipVersion==v && req.queryDomain.equals("www.example.com");
            byte[] reply=DnsPacketCodec.buildUdpResponse(req,DnsPacketCodec.buildBlockedDnsResponse(QUERY));
            assert reply[offset+1]==53 && reply[offset+2]==55 && (reply[offset+11]&15)==3;
            assert reply[offset+6]!=0 || reply[offset+7]!=0;
            assert DnsPacketCodec.parseUdpDns(packet,packet.length-1)==null;
            packet[offset+8+12]=(byte)255;
            assert DnsPacketCodec.parseUdpDns(packet,packet.length)==null;
        }
        Random random=new Random(27);
        for(int n=0;n<5000;n++) {
            byte[] mutated=aliases.clone();
            mutated[random.nextInt(mutated.length)]=(byte)random.nextInt();
            DnsAnswer.inspect(QUERY,mutated);
        }
        System.out.println("IPv4, IPv6, CNAME chaining, question matching and malformed responses passed");
    }
}
