package app.shielddns;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.URL;
import java.util.function.Predicate;
import javax.net.ssl.HttpsURLConnection;

/** Network I/O only. The caller selects one transport and validates the reply. */
final class DnsTransport {
    private DnsTransport() {}

    static byte[] queryDoH(String dohUrl, byte[] dnsQuery) {
        HttpsURLConnection conn = null;
        try {
            conn = (HttpsURLConnection) new URL(dohUrl).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/dns-message");
            conn.setRequestProperty("Accept", "application/dns-message");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(dnsQuery);
                os.flush();
            }
            if (conn.getResponseCode() == 200 && conn.getContentType() != null
                    && conn.getContentType().split(";",2)[0].trim().equalsIgnoreCase("application/dns-message")) {
                try (InputStream is = conn.getInputStream();
                     ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[1024];
                    int r;
                    while ((r = is.read(buf)) != -1) {
                        if (baos.size()+r > 4048) return null;
                        baos.write(buf,0,r);
                    }
                    return baos.toByteArray();
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    static byte[] queryUdp(InetSocketAddress server, byte[] dnsQuery, Predicate<DatagramSocket> protect) {
        try (DatagramSocket socket = new DatagramSocket()) {
            if (!protect.test(socket)) return null;
            socket.setSoTimeout(2500);
            socket.connect(server);
            socket.send(new DatagramPacket(dnsQuery,dnsQuery.length));

            byte[] respBuf = new byte[4096];
            DatagramPacket inPkt = new DatagramPacket(respBuf, respBuf.length);
            socket.receive(inPkt);

            byte[] out = new byte[inPkt.getLength()];
            System.arraycopy(respBuf, 0, out, 0, inPkt.getLength());
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }
}
