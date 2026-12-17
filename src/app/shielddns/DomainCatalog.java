package app.shielddns;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.Locale;

/** Labels describe domain lists, independently of the user's filtering switches. */
final class DomainCatalog {
    enum Kind {
        ALIAS("Blocked alias", "An alias in the DNS answer matched a blocking rule."),
        AD("Ads", "Listed as an advertising domain."),
        TRACKER("Tracker", "Listed for analytics or tracking."),
        SOCIAL("Tracker", "Listed for social advertising or tracking."),
        DEVICE("Tracker", "Listed for device analytics or advertising."),
        SHARED("Essential", "May serve both ordinary content and ads. DNS cannot separate them."),
        ESSENTIAL("Essential", "May be needed for sign-in, updates, notifications or connectivity."),
        UNKNOWN("Unknown", "No matching category. This does not establish what the app requested.");

        final String label, detail;
        Kind(String label, String detail) { this.label=label; this.detail=detail; }
        boolean isFilter() { return this==AD || this==TRACKER || this==SOCIAL || this==DEVICE; }
        boolean enabled(boolean ads, boolean trackers, boolean social, boolean device) {
            if (this==SOCIAL) return social;
            if (this==DEVICE) return device;
            return (this==AD && ads) || (this==TRACKER && trackers);
        }
    }

    private static final String[] ADS_DOMAINS = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com", "tpc.googlesyndication.com",
            "ads.youtube.com", "imasdk.googleapis.com", "adservice.google.co.in",
            "ads.amazon.com", "mads.amazon.com", "mads-eu.amazon.com", "mads-fe.amazon.com",
            "amazon-adsystem.amazon.com", "ads.netflix.com", "ads.hotstar.com", "jioads.jio.com",
            "jioads.akamaized.net", "ads.jiocinema.com", "springserve.com", "fwmrm.net",
            "spotx.tv", "spotxcdn.com", "tremorhub.com", "smartclip.tv", "aniview.com",
            "ads.google.com", "admob.com",
            "amazon-adsystem.com", "aax.amazon-adsystem.com", "mads.amazon-adsystem.com",
            "unityads.unity3d.com", "cdp.cloud.unity3d.com", "config.unityads.unity3d.com",
            "applovin.com", "applvn.com", "d.applovin.com", "rt.applovin.com",
            "vungle.com", "ads.api.vungle.com", "events.api.vungle.com",
            "ironsrc.com", "isprog.com", "supersonicads.com",
            "inmobi.com", "inmobicdn.net", "chartboost.com", "mopub.com",
            "adcolony.com", "adc3-launch.adcolony.com", "startappservice.com", "startappexchange.com",
            "pangle.io", "pangolin-sdk-toutiao.com", "sf16-fe-tos-sg.i18n-pglstatp.com",
            "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "mgid.com",
            "pubmatic.com", "rubiconproject.com", "openx.net", "adnxs.com", "casalemedia.com",
            "smartadserver.com", "advertising.com", "adroll.com", "mediavine.com",
            "smaato.net", "fyber.com", "inner-active.mobi", "liftoff.io", "mintegral.com",
            "rayjump.com", "bidswitch.net", "sharethrough.com", "triplelift.com",
            "indexww.com", "3lift.com", "spotxchange.com", "teads.tv", "yieldmo.com",
            "adsrvr.org", "adservice.google.co.uk", "ads.microsoft.com", "adsdk.microsoft.com",
            "ad.doubleclick.net", "adnxs-simple.com", "adtechus.com", "adzerk.net",
            "contextual.media.net", "smartclip.net", "adition.com", "adform.com", "ads.stickyadstv.com",
            "adswizz.com", "ad-delivery.net", "admanmedia.com", "adserver.snapads.com",
            "adtech.yahooinc.com", "adserver.adtech.de",
            "ads.mopub.com", "mobileads.msn.com", "ads.pubmatic.com", "yieldlab.net",
            "adtech.de", "adform.net", "revcontent.com", "zemanta.com", "propellerads.com",
            "popads.net", "popcash.net", "exoclick.com", "juicyads.com", "adsterra.com"
    };

    private static final String[] TRACKERS = {
            "analytics.amazon.com", "analytics.youtube.com", "analytics.netflix.com",
            "sanalytics.disneyplus.com", "collect.media.jio.com", "device-metrics-us.amazon.com",
            "google-analytics.com", "analytics.google.com", "app-measurement.com",
            "firebase-settings.crashlytics.com", "clarity.ms", "mouseflow.com", "matomo.cloud",
            "stats.wp.com", "track.hubspot.com", "analytics.amplitude.com",
            "clevertap.com", "wzrkt.com", "in1.clevertap-prod.com", "sdk.iad-01.braze.com",
            "adjust.com", "app.adjust.com", "appsflyer.com", "t.appsflyer.com",
            "mixpanel.com", "api.mixpanel.com",
            "amplitude.com", "api.amplitude.com", "flurry.com", "data.flurry.com",
            "scorecardresearch.com", "quantserve.com", "comscore.com", "chartbeat.net",
            "hotjar.com", "fullstory.com", "segment.io", "api.segment.io",
            "braze.com", "clevertap-prod.com", "moengage.com",
            "bugsnag.com", "sentry.io", "newrelic.com", "mobile-collector.newrelic.com",
            "omtrdc.net", "demdex.net", "everesttech.net", "bluekai.com", "krxd.net",
            "exelator.com", "rlcdn.com", "tapad.com", "lotame.com", "liveramp.com"
    };

    private static final String[] SOCIAL_TRACKER_DOMAINS = {
            "an.facebook.com", "ads.facebook.com", "pixel.facebook.com",
            "ads.tiktok.com", "analytics.tiktok.com", "log-va.tiktokv.com", "mon-va.tiktokv.com",
            "ads.snapchat.com", "tr.snapchat.com", "sc-analytics.appspot.com",
            "ads.twitter.com", "ads-api.twitter.com", "analytics.twitter.com",
            "ads.linkedin.com", "px.ads.linkedin.com", "ads.pinterest.com", "trk.pinterest.com",
            "ads.reddit.com", "events.redditmedia.com", "ads.yahoo.com", "analytics.yahoo.com"
    };

    private static final String[] OEM_TELEMETRY_DOMAINS = {
            "samsungads.com", "smetrics.samsung.com", "ad.samsungadhub.com",
            "tracking.miui.com", "data.mistat.xiaomi.com", "sdkconfig.ad.xiaomi.com",
            "api.ad.xiaomi.com", "globalapi.ad.xiaomi.com", "metrics.data.hicloud.com",
            "logservice.hicloud.com", "ads.heytapmobi.com", "adx.ads.oppomobile.com",
            "data.ads.oppomobile.com", "open.oneplus.net", "metrics.icloud.com",
            "iadsdk.apple.com", "advertising.apple.com", "events.data.microsoft.com",
            "vortex.data.microsoft.com", "telemetry.microsoft.com", "log.umsns.com"
    };

    private static Set<String> set(String... values) { return new HashSet<>(Arrays.asList(values)); }
    private static final Set<String> ADS = set(ADS_DOMAINS);
    private static final Set<String> TRACKING = set(TRACKERS);
    private static final Set<String> SOCIAL = set(SOCIAL_TRACKER_DOMAINS);
    private static final Set<String> TELEMETRY = set(OEM_TELEMETRY_DOMAINS);

    // Never infer that an entire media or login namespace is an ad server.
    private static final Set<String> CONTENT = set(
            "googlevideo.com","googleusercontent.com","ytimg.com","ggpht.com","gstatic.com",
            "nflxvideo.net","nflximg.net","nflxso.net","scdn.co","spotifycdn.com",
            "fbcdn.net","cdninstagram.com","twimg.com","redd.it","redditmedia.com",
            "tiktokcdn.com","tiktokv.us","ttvnw.net","jtvnw.net","vimeocdn.com",
            "sndcdn.com","mzstatic.com","media-amazon.com","ssl-images-amazon.com",
            "discordapp.net","cdn.discordapp.com","whatsapp.net","pinimg.com","snapkit.com");
    private static final Set<String> CORE = set(
            "atv-ps.amazon.com","bifrost-api.hotstar.com","accounts.google.com","play.googleapis.com","android.clients.google.com",
            "mtalk.google.com","fcm.googleapis.com","firebaseinstallations.googleapis.com",
            "connectivitycheck.gstatic.com","clients3.google.com","onesignal.com",
            "login.live.com","login.microsoftonline.com","account.microsoft.com",
            "windowsupdate.com","appleid.apple.com","push.apple.com","icloud.com",
            "accounts.spotify.com","auth0.com","okta.com","branch.io","app.link");
    private static final Set<String> PAYMENTS=set("npci.org.in","upi.npci.org.in","bhimupi.org.in",
            "razorpay.com","razorpay.in","paytm.com","paytm.in","phonepe.com","payu.in",
            "cashfree.com","ccavenue.com","billdesk.com","stripe.com","stripe.network",
            "paypal.com","paypalobjects.com","pay.google.com","payments.google.com","juspay.in");
    private static final Set<String> VIDEO=set("googlevideo.com","nflxvideo.net","ttvnw.net",
            "vimeocdn.com","aiv-cdn.net","aiv-delivery.net","primevideo.com","hotstar-cdn.net","hotstar.com","jiohotstar.com","jiocinema.com");
    private static final Set<String> PUSH=set("mtalk.google.com","fcm.googleapis.com","onesignal.com","push.apple.com");
    private static final Set<String> AUTH=set("accounts.google.com","appleid.apple.com","login.live.com",
            "login.microsoftonline.com","account.microsoft.com","accounts.spotify.com","auth0.com","okta.com");
    private static final Set<String> ASSETS=set("googleusercontent.com","ytimg.com","ggpht.com","gstatic.com","fbcdn.net","cdninstagram.com");
    // A specific listed tenant can be filtered. The parent itself must stay usable.
    private static final Set<String> MULTI = set(
            "cloudfront.net","akamaized.net","akamaihd.net","akamai.net","edgekey.net",
            "amazonaws.com","azureedge.net","fastly.net","cloudflare.com","cloudflare.net",
            "googleapis.com","appspot.com","github.io","githubusercontent.com","pages.dev",
            "google.com","youtube.com","android.com","googleplay.com","apple.com","microsoft.com",
            "amazon.com","netflix.com","spotify.com","tiktok.com","facebook.com","instagram.com",
            "snapchat.com","whatsapp.com","twitter.com","x.com","twitch.tv","reddit.com",
            "discord.com","linkedin.com","pinterest.com","github.com","bing.com","yahoo.com");
    static {
        CORE.addAll(PAYMENTS);
        CORE.addAll(PUSH);
        CORE.addAll(AUTH);
        CONTENT.addAll(ASSETS);
        MULTI.addAll(VIDEO);
    }

    static String warning(String d) {
        if (hasSuffix(d,PAYMENTS)) return "Payments and UPI transfers may fail.";
        if (hasSuffix(d,PUSH)) return "Apps may stop receiving push notifications.";
        if (hasSuffix(d,AUTH)) return "You may be unable to sign in or renew your session.";
        if (hasSuffix(d,ASSETS)) return "Images, avatars and other app assets may stop loading.";
        if (d.equals("googlevideo.com") || d.endsWith(".googlevideo.com")) return "YouTube videos may stop playing.";
        if (hasSuffix(d,VIDEO)) return "Video playback and downloads may stop working.";
        if (hasSuffix(d,CORE)) return "System services, app updates or connectivity checks may fail.";
        if (hasSuffix(d,CONTENT) || hasSuffix(d,MULTI)) return "This host can deliver shared content. Blocking it may break playback or apps.";
        return "This host is unclassified. Blocking it could affect other apps.";
    }

    static volatile FilterData extra = FilterData.EMPTY;

    static boolean hasSuffix(String d, Set<String> names) {
        while (true) {
            if (names.contains(d)) return true;
            int i=d.indexOf('.');
            if (i<0) return false;
            d=d.substring(i+1);
        }
    }

    private static final java.util.regex.Pattern SECOND_LEVEL=java.util.regex.Pattern.compile(
            "(?:co|com|net|gov|edu|ac|org|ne|or)\\.[a-z]{2}");

    static boolean protectedName(String d) {
        return MULTI.contains(d) || hasSuffix(d,CORE) || hasSuffix(d,CONTENT)
                || SECOND_LEVEL.matcher(d).matches();
    }

    static Kind classify(String raw) {
        String d=raw.toLowerCase(Locale.ROOT);
        if (d.endsWith(".")) d=d.substring(0,d.length()-1);
        FilterData feed=extra;
        Kind listed=null;
        boolean shared=false;
        for (String key=d;;) {
            if (CORE.contains(key)) return Kind.ESSENTIAL;
            if (CONTENT.contains(key)) return Kind.SHARED;
            if (SOCIAL.contains(key)) return Kind.SOCIAL;
            if (TELEMETRY.contains(key)) return Kind.DEVICE;
            if (TRACKING.contains(key)) return Kind.TRACKER;
            if (ADS.contains(key)) return Kind.AD;
            if (MULTI.contains(key)) shared=true;
            else if (listed==null) {
                if (feed.ads.contains(key)) listed=Kind.AD;
                else if (feed.trackers.contains(key)) listed=Kind.TRACKER;
            }
            int dot=key.indexOf('.');
            if (dot<0) break;
            key=key.substring(dot+1);
        }
        return listed!=null ? listed : shared ? Kind.SHARED : Kind.UNKNOWN;
    }
}
