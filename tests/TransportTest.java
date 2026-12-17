package app.shielddns;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.net.*;
import java.util.Arrays;
import java.util.HexFormat;
import javax.net.ssl.SSLContext;

/** Actual loopback TLS and UDP sockets. Test certificates stay in the JVM process. */
public class TransportTest {
    private static final byte[] REQUEST=HexFormat.of().parseHex(
            "123401000001000000000000076578616d706c6503636f6d0000010001");
    private static final byte[] RESPONSE=HexFormat.of().parseHex(
            "123481800001000100000000076578616d706c6503636f6d0000010001c00c000100010000003c0004c0000201");

    public static void main(String[] args) throws Exception {
        InetSocketAddress loopback=new InetSocketAddress("127.0.0.1",0);
        HttpsServer server=HttpsServer.create(loopback,0);
        server.setHttpsConfigurator(new HttpsConfigurator(SSLContext.getDefault()));
        server.createContext("/", exchange -> {
            try (exchange) {
                if (!"POST".equals(exchange.getRequestMethod())
                        || !"application/dns-message".equals(exchange.getRequestHeaders().getFirst("Content-Type"))
                        || !Arrays.equals(REQUEST,exchange.getRequestBody().readAllBytes())) {
                    exchange.sendResponseHeaders(400,-1);
                    return;
                }
                String path=exchange.getRequestURI().getPath();
                if (path.equals("/redirect")) {
                    exchange.getResponseHeaders().set("Location","/dns-query");
                    exchange.sendResponseHeaders(307,-1);
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type",path.equals("/wrong") ?
                        "text/html" : "application/dns-message");
                byte[] body=path.equals("/oversized") ? new byte[5000] : RESPONSE;
                exchange.sendResponseHeaders(200,body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            String base="https://127.0.0.1:"+server.getAddress().getPort();
            byte[] reply=DnsTransport.queryDoH(base+"/dns-query",REQUEST);
            assert Arrays.equals(RESPONSE,reply);
            assert DnsAnswer.inspect(REQUEST,reply)!=null;
            for(String path:new String[]{"/redirect","/wrong","/oversized"})
                assert DnsTransport.queryDoH(base+path,REQUEST)==null;
        } finally { server.stop(0); }
        try (DatagramSocket resolver=new DatagramSocket(loopback)) {
            resolver.setSoTimeout(3500);
            InetSocketAddress addr=(InetSocketAddress)resolver.getLocalSocketAddress();
            assert DnsTransport.queryUdp(addr,REQUEST,s->false)==null;
            Thread worker = new Thread(() -> {
                try {
                    DatagramPacket in=new DatagramPacket(new byte[512],512);
                    resolver.receive(in);
                    resolver.send(new DatagramPacket(RESPONSE,RESPONSE.length,in.getSocketAddress()));
                } catch(Exception ex) { throw new AssertionError(ex); }
            });
            worker.start();
            assert Arrays.equals(RESPONSE,DnsTransport.queryUdp(addr,REQUEST,s->true));
            worker.join();
        }
        System.out.println("Loopback DoH, redirects, wrong media type, size cap, socket protection and UDP passed");
    }
}
