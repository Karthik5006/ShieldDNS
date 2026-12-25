package app.shielddns;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class SyncTest {
    static class Response extends HttpURLConnection {
        private final byte[] data;
        boolean read;
        Response(int status,String text) throws Exception {
            super(new URL("https://example.invalid/list"));
            responseCode=status;
            data=text.getBytes(StandardCharsets.US_ASCII);
        }
        public int getResponseCode() { return responseCode; }
        public InputStream getInputStream() { read=true; return new ByteArrayInputStream(data); }
        public String getHeaderField(String name) {
            if ("ETag".equals(name)) return "\"abc\"";
            if ("Last-Modified".equals(name)) return "Sat, 12 Dec 2026 00:00:00 GMT";
            return null;
        }
        public void connect() {}
        public void disconnect() {}
        public boolean usingProxy() { return false; }
    }
    static String list(String title,String lines) {
        return "[Adblock Plus 2.0]\n! Title: "+title+"\n! Version: 202612120001\n"+lines+"\n";
    }
    public static void main(String[] args) throws Exception {
        AtomicBoolean cancel=new AtomicBoolean();
        ListSync.Feed a=ListSync.fetch(new Response(200,list("EasyList","||ads.testsite.org^")),"EasyList",null,cancel);
        ListSync.Feed t=ListSync.fetch(new Response(200,list("EasyPrivacy","@@||ads.testsite.org^")),"EasyPrivacy",null,cancel);
        ListSync first=new ListSync(a,t);
        assert first.build().ads.isEmpty();
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        first.write(bytes);
        ListSync saved=ListSync.read(new ByteArrayInputStream(bytes.toByteArray()));
        Response same=new Response(304,"");
        ListSync.Feed ad=ListSync.fetch(same,"EasyList",saved.ads,cancel);
        assert ad==saved.ads && !same.read;
        assert "\"abc\"".equals(same.getRequestProperty("If-None-Match"));
        assert "Sat, 12 Dec 2026 00:00:00 GMT".equals(same.getRequestProperty("If-Modified-Since"));
        ListSync.Feed changed=ListSync.fetch(new Response(200,list("EasyPrivacy","||tracking.testsite.org^")),
                "EasyPrivacy",saved.trackers,cancel);
        FilterData mixed=new ListSync(ad,changed).build();
        assert mixed.ads.contains("ads.testsite.org") && mixed.trackers.contains("tracking.testsite.org");
        assert saved.build().ads.isEmpty();
        Response failure=new Response(503,"");
        FilterTest.rejects(() -> ListSync.fetch(failure,"EasyList",saved.ads,cancel));
        FilterTest.rejects(() -> ListSync.fetch(same,"EasyList",null,cancel));
        FilterTest.rejects(() -> ListSync.read(new ByteArrayInputStream(bytes.toByteArray(),0,bytes.size()-4)));
        FilterData data;
        try(InputStream in=Files.newInputStream(Path.of("assets/filters.bin"))) { data=FilterData.read(in); }
        int size=((PackedDomains)data.ads).arrayBytes()+((PackedDomains)data.trackers).arrayBytes()+((PackedDomains)data.allow).arrayBytes();
        assert size<10*1024*1024 : "Packed size too large: "+size;
        DomainCatalog.extra=data;
        for(String d:data.ads) assert data.ads.contains(d);
        for(String d:data.trackers) assert data.trackers.contains(d);
        assert DomainCatalog.classify("checkout.razorpay.com")==DomainCatalog.Kind.ESSENTIAL;
        assert DomainCatalog.classify("upi.npci.org.in")==DomainCatalog.Kind.ESSENTIAL;
        assert DomainCatalog.warning("upi.npci.org.in").contains("UPI");
        assert DomainCatalog.warning("lh6.googleusercontent.com").contains("avatars");
        assert DomainCatalog.warning("mtalk.google.com").contains("notifications");
        assert DomainCatalog.warning("accounts.google.com").contains("sign in");
        assert DomainCatalog.warning("rr3.googlevideo.com").contains("YouTube");
        assert DomainCatalog.Kind.AD.enabled(true,false,false,false);
        assert !DomainCatalog.Kind.AD.enabled(false,true,false,false);
        assert !DomainCatalog.Kind.TRACKER.enabled(true,false,false,false);
        assert DomainCatalog.Kind.TRACKER.enabled(false,true,false,false);
        System.out.println("Conditional updates, gzip recovery, warnings and category switches passed");
        System.out.println("Packed data and hash slots for "+data.size()+" rules: "+size+" bytes");
    }
}
