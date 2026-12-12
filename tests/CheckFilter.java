import java.net.*;
import java.io.*;
public class CheckFilter {
  public static void main(String[] args) throws Exception {
    for (String domain : new String[]{"test.doubleclick.net","test.adskeeper.com","test.00px.net",
            "analytics.tiktok.com","events.data.microsoft.com","unityads.unity3d.com"}) {
      check(domain);
    }
  }
  static void check(String domain) throws Exception {
    ByteArrayOutputStream q = new ByteArrayOutputStream();
    q.write(new byte[]{0x12,0x34,1,0,0,1,0,0,0,0,0,0});
    for(String part : domain.split("[.]")) {
      q.write(part.length());
      q.write(part.getBytes("US-ASCII"));
    }
    q.write(new byte[]{0,0,1,0,1});
    byte[] question = q.toByteArray();
    try(DatagramSocket socket = new DatagramSocket()) {
      socket.setSoTimeout(8000);
      socket.connect(InetAddress.getByName("10.215.173.2"),53);
      socket.send(new DatagramPacket(question,question.length));
      byte[] answer = new byte[512];
      DatagramPacket response = new DatagramPacket(answer,answer.length);
      socket.receive(response);
      if(answer[0]!=0x12 || answer[1]!=0x34 || (answer[3]&15)!=3 || (answer[2]&128)==0)
        throw new IOException("Unexpected DNS response");
      System.out.println("Local VPN correctly returned NXDOMAIN for "+domain);
    }
  }
}
