package app.shielddns;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static app.shielddns.DomainCatalog.Kind.*;

public class FilterTest {
    private static byte[] feed(String title,String rules) {
        return ("[Adblock Plus 2.0]\n! Title: "+title+"\n! Version: 202612110001\n"+rules)
                .getBytes(StandardCharsets.UTF_8);
    }

    interface Check { void run() throws IOException; }
    static void rejects(Check check) {
        try { check.run(); throw new AssertionError("Should reject invalid list"); }
        catch (IOException expected) { }
    }

    public static void main(String[] args) throws Exception {
        String rules="||ads.example.com^\n||deny.example.com^\n||img.example.com/banner^\n"
                +"||metrics.example.com^$third-party\n||*.example.com^\n||googlevideo.com^\n"
                +"||foo.nflxvideo.net^\n||cloudfront.net^\n||accounts.google.com^\n"
                +"||example.com##.banner\n||com^\n||co.uk^\n||127.0.0.1^\n||bad..test^\n";
        FilterData.Source ad=new FilterData.Source(feed("EasyList",rules),"EasyList");
        FilterData.Source track=new FilterData.Source(feed("EasyPrivacy",
                "@@||good.deny.example.com/video\n||track.example.com^\n||ads.example.com^\n"),"EasyPrivacy");
        FilterData pair=FilterData.merge(ad,track);
        assert pair.ads.equals(Set.of("ads.example.com")) : pair.ads;
        assert pair.trackers.equals(Set.of("track.example.com"));
        rejects(() -> pair.validate(FilterData.EMPTY));
        rejects(() -> new FilterData.Source(feed("EasyList","||example.org^"),"EasyList"));
        rejects(() -> new FilterData.Source(feed("EasyPrivacy",rules),"EasyList"));
        rejects(() -> new FilterData.Source("not a list\n".getBytes(),"EasyList"));
        DomainCatalog.extra=pair;
        assert DomainCatalog.classify("sub.Ads.example.com.")==AD;
        assert DomainCatalog.classify("badads.example.com")==UNKNOWN;
        assert DomainCatalog.classify("track.example.com")==TRACKER;
        assert !AD.enabled(false,false,true,true);
        assert !TRACKER.enabled(false,false,true,true);
        assert !SOCIAL.enabled(true,true,false,true);
        assert !DEVICE.enabled(true,true,true,false);
        assert DEVICE.enabled(false,false,false,true);
        assert !UNKNOWN.enabled(true,true,true,true);
        assert !SHARED.enabled(true,true,true,true);
        assert !ESSENTIAL.enabled(true,true,true,true);

        byte[] offline=Files.readAllBytes(Path.of("assets/filters.bin"));
        rejects(() -> FilterData.read(new ByteArrayInputStream(offline,0,offline.length/3)));
        FilterData data=FilterData.read(new ByteArrayInputStream(offline));
        data.validate(data);
        DomainCatalog.extra=data;
        assert data.size()>80000;
        assert DomainCatalog.classify("test.moatads.com")==UNKNOWN; // published site exceptions
        assert DomainCatalog.classify("test.adskeeper.com")==AD;
        assert DomainCatalog.classify("00px.net")==TRACKER;
        assert DomainCatalog.classify("analytics.tiktok.com")==SOCIAL;
        assert DomainCatalog.classify("stats.wp.com")==TRACKER;
        assert DomainCatalog.classify("events.data.microsoft.com")==DEVICE;
        assert DomainCatalog.classify("unityads.unity3d.com")==AD;
        assert DomainCatalog.classify("ads.facebook.com")==SOCIAL;
        for (String d:List.of("rr3---sn.googlevideo.com","lh6.googleusercontent.com","yt3.googleusercontent.com",
                "i.scdn.co","video.fbcdn.net","movies.nflxvideo.net","abc.akamaized.net","cdn.discordapp.com",
                "foo.tiktokcdn.com","vod.ttvnw.net","not-an-ad.cloudfront.net")) {
            assert DomainCatalog.classify(d)==SHARED : d;
        }
        for (String d:List.of("accounts.google.com","login.microsoftonline.com","mtalk.google.com",
                "fcm.googleapis.com","appleid.apple.com","onesignal.com","connectivitycheck.gstatic.com")) {
            assert DomainCatalog.classify(d)==ESSENTIAL : d;
        }
        assert DomainCatalog.classify("notgooglevideo.com.invalid")==UNKNOWN;
        assert DomainCatalog.classify("test.doubleclick.net")==AD;
        assert DomainCatalog.classify("adform.net")==AD;
        var out=new ByteArrayOutputStream();
        data.write(out);
        FilterData copy=FilterData.read(new ByteArrayInputStream(out.toByteArray()));
        assert copy.ads.equals(data.ads) && copy.trackers.equals(data.trackers);
        System.out.println("Feed import, rejection, round-trip and cross-app labels passed for "+data.size()+" rules");
    }
}
