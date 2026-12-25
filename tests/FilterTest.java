package app.shielddns;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static app.shielddns.DomainCatalog.Kind.*;

public class FilterTest {
    private static byte[] feed(String title, String rules) {
        return ("[Adblock Plus 2.0]\n! Title: " + title + "\n! Version: 202612110001\n" + rules)
                .getBytes(StandardCharsets.UTF_8);
    }

    interface Check { void run() throws IOException; }
    static void rejects(Check check) {
        try { check.run(); throw new AssertionError("Should reject invalid list"); }
        catch (IOException expected) { }
    }

    public static void main(String[] args) throws Exception {
        String rules = "||ads.example.com^\n||deny.example.com^\n||img.example.com/banner^\n"
                + "||metrics.example.com^$third-party\n||*.example.com^\n||googlevideo.com^\n"
                + "||foo.nflxvideo.net^\n||cloudfront.net^\n||accounts.google.com^\n"
                + "||example.com##.banner\n||com^\n||co.uk^\n||127.0.0.1^\n||bad..test^\n";
        FilterData.Source ad = new FilterData.Source(feed("EasyList", rules), "EasyList");
        FilterData.Source track = new FilterData.Source(feed("EasyPrivacy",
                "@@||good.deny.example.com/video\n@@||safe.deny.example.com^|\n||track.example.com^\n||ads.example.com^\n"), "EasyPrivacy");
        // AdGuard hostlist-compiler format (no trailing newline, ! Last modified header)
        byte[] mobileBytes = ("!\n! Title: AdGuard DNS filter\n! Last modified: 2026-12-25T08:11:35.110Z\n"
                + "||mobilead.example.net^\n@@||ok.mobilead.example.net^|")
                .getBytes(StandardCharsets.UTF_8);
        FilterData.Source mobile = new FilterData.Source(mobileBytes, "AdGuard DNS filter");
        assert mobile.version == 202612250811L;

        FilterData merged = FilterData.merge(ad, track, mobile);
        // Path-scoped @@||good.deny.example.com/video must NOT unblock deny.example.com.
        assert merged.ads.contains("deny.example.com") : merged.ads;
        assert merged.ads.contains("ads.example.com") : merged.ads;
        assert merged.ads.contains("mobilead.example.net") : merged.ads;
        assert merged.trackers.equals(Set.of("track.example.com"));
        assert merged.allow.contains("safe.deny.example.com") && merged.allow.contains("ok.mobilead.example.net");
        assert !merged.allow.contains("good.deny.example.com");

        rejects(() -> merged.validate(FilterData.EMPTY));
        rejects(() -> new FilterData.Source(feed("EasyList", "||example.org^"), "EasyList"));
        rejects(() -> new FilterData.Source(feed("EasyPrivacy", rules), "EasyList"));
        rejects(() -> new FilterData.Source("not a list\n".getBytes(), "EasyList"));

        DomainCatalog.extra = merged;
        assert DomainCatalog.classify("sub.Ads.example.com.") == AD;
        assert DomainCatalog.classify("badads.example.com") == UNKNOWN;
        assert DomainCatalog.classify("track.example.com") == TRACKER;
        assert DomainCatalog.classify("safe.deny.example.com") == UNKNOWN;
        assert DomainCatalog.classify("other.deny.example.com") == AD;
        assert DomainCatalog.classify("ok.mobilead.example.net") == UNKNOWN;
        assert DomainCatalog.classify("banner.mobilead.example.net") == AD;
        assert !AD.enabled(false, false, true, true);
        assert !TRACKER.enabled(false, false, true, true);
        assert !SOCIAL.enabled(true, true, false, true);
        assert !DEVICE.enabled(true, true, true, false);
        assert DEVICE.enabled(false, false, false, true);
        assert !UNKNOWN.enabled(true, true, true, true);
        assert !SHARED.enabled(true, true, true, true);
        assert !ESSENTIAL.enabled(true, true, true, true);

        byte[] offline = Files.readAllBytes(Path.of("assets/filters.bin"));
        rejects(() -> FilterData.read(new ByteArrayInputStream(offline, 0, offline.length / 3)));
        FilterData data = FilterData.read(new ByteArrayInputStream(offline));
        data.validate(data);
        DomainCatalog.extra = data;
        assert data.size() > 200000 : "Expected 200k+ combined rules, got " + data.size();

        // Regression test: previously poisoned domains MUST now be blocked.
        for (String d : List.of("test.moatads.com", "z.moatads.com", "adsdk.microsoft.com",
                "test.doubleclick.net", "pubads.g.doubleclick.net", "adform.net", "test.adskeeper.com",
                "s0.2mdn.net", "ad.youtube.com", "admob.googleapis.com", "hesads.akamaized.net",
                "ads.hotstar.com", "adservice.hotstar.com", "ads.jiocinema.com", "ads.mxplayer.in",
                "ads.zee5.com", "ads.sonyliv.com", "ads-router-noneu.truecaller.com", "ads5.truecaller.com",
                "ads.spotify.com", "adeventtracker.spotify.com", "unityads.unity3d.com", "unity3dads.com",
                "ms.applovin.com", "moloco.com", "pangle-b.io", "mintegral.net", "tapjoy.com",
                "adsafeprotected.com", "doubleverify.com", "ads.instagram.com", "ads.facebook.com",
                "analytics.tiktok.com", "log.tiktokv.com", "alb.reddit.com", "ads-api.x.com",
                "adv.sec.miui.com", "data.mistat.india.xiaomi.com", "bdapi-in-ads.realmemobile.com",
                "adsfs.oppomobile.com", "adlog.vivo.com.cn", "config.samsungads.com",
                "events.data.microsoft.com", "appsflyersdk.com", "kochava.com", "00px.net", "stats.wp.com")) {
            assert DomainCatalog.classify(d).isFilter() : "Expected blocked: " + d + " got " + DomainCatalog.classify(d);
        }

        // Narrow AdGuard DNS exception stays allowed without unblocking parent doubleclick.net.
        assert DomainCatalog.classify("5471782.fls.doubleclick.net") == UNKNOWN;
        assert DomainCatalog.classify("fls.doubleclick.net") == AD;

        for (String d : List.of("rr3---sn.googlevideo.com", "lh6.googleusercontent.com", "yt3.googleusercontent.com",
                "i.scdn.co", "video.fbcdn.net", "movies.nflxvideo.net", "abc.akamaized.net", "cdn.discordapp.com",
                "foo.tiktokcdn.com", "vod.ttvnw.net", "not-an-ad.cloudfront.net", "hotstar.com", "jiohotstar.com")) {
            assert DomainCatalog.classify(d) == SHARED : d;
        }
        for (String d : List.of("accounts.google.com", "login.microsoftonline.com", "mtalk.google.com",
                "fcm.googleapis.com", "appleid.apple.com", "onesignal.com", "connectivitycheck.gstatic.com",
                "checkout.razorpay.com", "upi.npci.org.in", "phonepe.com", "paytm.com", "bifrost-api.hotstar.com",
                "atv-ps.amazon.com", "branch.io", "app.link")) {
            assert DomainCatalog.classify(d) == ESSENTIAL : d;
        }
        assert DomainCatalog.classify("notgooglevideo.com.invalid") == UNKNOWN;

        var out = new ByteArrayOutputStream();
        data.write(out);
        FilterData copy = FilterData.read(new ByteArrayInputStream(out.toByteArray()));
        assert copy.ads.equals(data.ads) && copy.trackers.equals(data.trackers) && copy.allow.equals(data.allow);
        System.out.println("Feed import, exception scoping, round-trip and major-app checks passed for " + data.size() + " rules (" + data.allow.size() + " exact exceptions)");
    }
}
