import java.net.*;
import java.io.*;

/** Android app_process check. Sends DNS queries only to the local ShieldDNS routes. */
public class CheckFilter {
    public static void main(String[] args) throws Exception {
        for (String domain : new String[]{"test.doubleclick.net","test.adskeeper.com","test.00px.net",
                "analytics.tiktok.com","events.data.microsoft.com","unityads.unity3d.com",
                "ads.hotstar.com","ads.youtube.com","aax.amazon-adsystem.com"}) {
            check("10.215.173.2",domain,1);
            check("fd00:1:fd00:1:fd00:1:fd00:2",domain,28);
        }
    }

    static void check(String server, String domain, int type) throws Exception {
        ByteArrayOutputStream q = new ByteArrayOutputStream();
        q.write(new byte[]{0x12,0x34,1,0,0,1,0,0,0,0,0,0});
        for (String part : domain.split("[.]")) {
            q.write(part.length());
            q.write(part.getBytes("US-ASCII"));
        }
        q.write(new byte[]{0,0,(byte)type,0,1});
        byte[] question = q.toByteArray();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(15000);
            socket.connect(InetAddress.getByName(server),53);
            socket.send(new DatagramPacket(question,question.length));
            byte[] answer = new byte[512];
            DatagramPacket response = new DatagramPacket(answer,answer.length);
            socket.receive(response);
            if (answer[0]!=0x12 || answer[1]!=0x34 || (answer[3]&15)!=3 || (answer[2]&128)==0)
                throw new IOException("Unexpected DNS response for "+domain);
            System.out.println(server+" NXDOMAIN "+domain);
        }
    }
}
