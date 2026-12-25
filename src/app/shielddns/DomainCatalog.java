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
            // Google / YouTube / AdMob / DoubleClick
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com", "tpc.googlesyndication.com",
            "video-ad-stats.googlesyndication.com", "ade.googlesyndication.com",
            "ad.youtube.com", "ads.youtube.com", "imasdk.googleapis.com",
            "admob.googleapis.com", "googleads.googleapis.com", "fundingchoicesmessages.google.com",
            "partnerad.l.google.com", "pagead.l.google.com", "adservice.google.co.in",
            "adservice.google.co.uk", "ads.google.com", "admob.com", "2mdn.net", "s0.2mdn.net", "s1.2mdn.net",
            // Amazon / Prime Video / Twitch
            "ads.amazon.com", "ads.amazon.in", "mads.amazon.com", "mads.amazon.in",
            "mads-eu.amazon.com", "mads-fe.amazon.com", "amazon-adsystem.amazon.com",
            "amazon-adsystem.com", "aax.amazon-adsystem.com", "aax-eu.amazon-adsystem.com",
            "aax-fe.amazon-adsystem.com", "s.amazon-adsystem.com", "c.amazon-adsystem.com",
            "mads.amazon-adsystem.com", "ads.netflix.com",
            // Indian OTT & major consumer apps
            "ads.hotstar.com", "adservice.hotstar.com", "pubads.hotstar.com", "hesads.akamaized.net",
            "jioads.jio.com", "jioads.akamaized.net", "jioads.ril.com", "rtb.jioads.jio.com",
            "ads.jiocinema.com", "ad.jiocinema.com",
            "ads.mxplayer.in", "ad.mxplayer.in",
            "ads.zee5.com", "adtech.zee5.com",
            "ads.sonyliv.com", "pubads.sonyliv.com",
            "ads-router-noneu.truecaller.com", "ads5.truecaller.com", "ads5-noneu.truecaller.com",
            "ads.glance.com", "ads.sharechat.com", "ads.dailyhunt.in", "ads.flipkart.com",
            // Spotify ads (playback hosts remain protected)
            "ads.spotify.com", "ads-fa.spotify.com",
            // Video & CTV ad servers
            "springserve.com", "fwmrm.net", "spotx.tv", "spotxcdn.com", "tremorhub.com",
            "smartclip.tv", "smartclip.net", "aniview.com", "serving-sys.com", "bs.serving-sys.com",
            // Mobile game & app mediation SDKs
            "unityads.unity3d.com", "unity3dads.com", "cdp.cloud.unity3d.com",
            "config.unityads.unity3d.com", "webview.unityads.unity3d.com",
            "auction.unityads.unity3d.com", "adserver.unityads.unity3d.com",
            "publisher-config.unityads.unity3d.com",
            "applovin.com", "applvn.com", "d.applovin.com", "rt.applovin.com", "ms.applovin.com",
            "prod-a.applovin.com", "prod-mediate-events.applovin.com", "img.applovin.com",
            "vid.applovin.com", "assets.applovin.com", "d.applvn.com", "ms4.applvn.com",
            "vungle.com", "vungle.io", "ads.api.vungle.com", "events.api.vungle.com",
            "adx.ads.vungle.com", "config.vungle.com",
            "ironsrc.com", "ironsource.mobi", "isprog.com", "supersonicads.com",
            "init.supersonicads.com", "logs.supersonic.com", "outcome-ssp.supersonicads.com",
            "inmobi.com", "inmobicdn.net", "inmobi.cn", "config.inmobi.com", "telemetry.sdk.inmobi.com",
            "chartboost.com", "chartboost.io", "api.chartboost.com", "da.chartboost.com", "live.chartboost.com",
            "mopub.com", "ads.mopub.com",
            "adcolony.com", "adcolony.io", "adc3-launch.adcolony.com",
            "start.io", "startapp.com", "startappservice.com", "startappexchange.com",
            "init.startappservice.com", "req.startappservice.com", "infoevent.startappservice.com",
            "pangle.io", "pangle-b.io", "pangolin-sdk-toutiao.com", "pangolin-sdk-toutiao-b.com",
            "sf16-fe-tos-sg.i18n-pglstatp.com", "sf16-static.i18n-pglstatp.com", "i18n-pglstatp.com",
            "mintegral.com", "mintegral.net", "mtgglobals.com", "rayjump.com", "rayjump.net", "adx.rayjump.com",
            "liftoff.io", "liftoff-creatives.io", "moloco.com", "ads.moloco.com", "adsmoloco.com", "cdn-f.adsmoloco.com",
            "ads.bigo.sg", "api.bigo.sg", "mobilefuse.com", "mfx.mobilefuse.com",
            "pubnative.net", "hybid.pubnative.net", "appodeal.com", "appodealx.com",
            "tapjoy.com", "tapjoyads.com", "ogury.com", "presage.io", "ad.presage.io",
            "greedygame.com", "sdk.greedygame.com", "toponad.com", "anythinktech.com", "tradplusad.com",
            "superawesome.tv", "kidoz.net", "digitalturbine.com", "fyber.com", "fyber.io", "inner-active.mobi",
            // Ad networks, SSPs, native & verification
            "criteo.com", "criteo.net", "taboola.com", "taboolasyndication.com", "trc.taboola.com",
            "outbrain.com", "outbrainimg.com", "mgid.com", "mgid.net",
            "adskeeper.com", "adskeeper.co.uk", "moatads.com", "moatpixel.com",
            "adsafeprotected.com", "doubleverify.com", "tps.doubleverify.com", "iasds01.com",
            "pubmatic.com", "ads.pubmatic.com", "rubiconproject.com", "openx.net", "adnxs.com",
            "adnxs-simple.com", "casalemedia.com", "smartadserver.com", "advertising.com",
            "adroll.com", "mediavine.com", "smaato.net", "bidswitch.net", "sharethrough.com",
            "triplelift.com", "indexww.com", "3lift.com", "spotxchange.com", "teads.tv", "teads.com",
            "yieldmo.com", "adsrvr.org", "ads.microsoft.com", "adsdk.microsoft.com", "mobileads.msn.com",
            "adtechus.com", "adtech.de", "adtech.yahooinc.com", "adserver.adtech.de", "adzerk.net",
            "media.net", "contextual.media.net", "adservetx.media.net", "adition.com",
            "adform.com", "adform.net", "ads.stickyadstv.com", "adswizz.com", "ad-delivery.net",
            "admanmedia.com", "adserver.snapads.com", "yieldlab.net", "gumgum.com", "kargo.com",
            "amobee.com", "nativo.com", "revcontent.com", "zemanta.com", "propellerads.com",
            "popads.net", "popcash.net", "exoclick.com", "juicyads.com", "adsterra.com",
            "an.yandex.ru", "yandexadexchange.net", "atdmt.com", "ad.atdmt.com"
    };

    private static final String[] TRACKERS = {
            // Major app analytics & telemetry
            "analytics.amazon.com", "analytics.youtube.com", "analytics.netflix.com",
            "sanalytics.disneyplus.com", "collect.media.jio.com", "analytics.jio.com",
            "analytics.mxplayer.in", "analytics.truecaller.com",
            "device-metrics-us.amazon.com", "device-metrics-us-2.amazon.com",
            "fls-na.amazon.com", "fls-eu.amazon.com", "fls-fe.amazon.com",
            "spade.twitch.tv", "countess.twitch.tv",
            "adeventtracker.spotify.com", "analytics.spotify.com", "bloodhound.spotify.com",
            "log.spotify.com", "log2.spotify.com", "pixel.spotify.com", "pixel-static.spotify.com",
            "crashdump.spotify.com",
            "google-analytics.com", "analytics.google.com", "app-measurement.com",
            "app-analytics-services.com", "firebase-settings.crashlytics.com", "crashlytics.com",
            "clarity.ms", "mouseflow.com", "matomo.cloud", "stats.wp.com", "track.hubspot.com",
            // Attribution & marketing SDKs
            "clevertap.com", "wzrkt.com", "in1.clevertap-prod.com", "clevertap-prod.com",
            "braze.com", "sdk.iad-01.braze.com", "moengage.com",
            "webengage.com", "webengage.co", "c.webengage.com",
            "adjust.com", "app.adjust.com", "adjust.io", "adjust.net.in", "s2s.adjust.com",
            "appsflyer.com", "t.appsflyer.com", "appsflyersdk.com", "cdn-settings.appsflyersdk.com",
            "gcdsdk.appsflyer.com", "launches.appsflyer.com", "conversions.appsflyer.com",
            "inapps.appsflyer.com", "attr.appsflyer.com",
            "singular.net", "sdk-api-v1.singular.net", "kochava.com", "control.kochava.com",
            "tenjin.io", "track.tenjin.com", "localytics.com", "swrve.com", "leanplum.com",
            "urbanairship.com", "fpjs.io", "bugly.qq.com",
            "mixpanel.com", "api.mixpanel.com", "amplitude.com", "api.amplitude.com",
            "analytics.amplitude.com", "flurry.com", "data.flurry.com",
            "scorecardresearch.com", "quantserve.com", "quantcount.com", "comscore.com",
            "chartbeat.net", "hotjar.com", "fullstory.com",
            "segment.io", "api.segment.io", "segment.com", "cdn.segment.com", "api.segment.com",
            "mparticle.com", "bugsnag.com", "sentry.io", "newrelic.com", "mobile-collector.newrelic.com",
            "omtrdc.net", "demdex.net", "everesttech.net", "bluekai.com", "krxd.net",
            "exelator.com", "rlcdn.com", "tapad.com", "lotame.com", "liveramp.com"
    };

    private static final String[] SOCIAL_TRACKER_DOMAINS = {
            "an.facebook.com", "ads.facebook.com", "ad.facebook.com", "pixel.facebook.com",
            "tr.facebook.com", "analytics.facebook.com", "ads.instagram.com",
            "ads.tiktok.com", "ads-sg.tiktok.com", "ads-api.tiktok.com", "analytics.tiktok.com",
            "analytics-sg.tiktok.com", "log.tiktokv.com", "log-va.tiktokv.com",
            "mon.tiktokv.com", "mon-va.tiktokv.com", "mon-sg.tiktok.com",
            "log.byteoversea.com", "mon.byteoversea.com", "maliva-mcs.byteoversea.com", "mssdk.byteoversea.com",
            "ads.snapchat.com", "ads.api.snapchat.com", "tr.snapchat.com",
            "app-analytics.snapchat.com", "app-analytics-v2.snapchat.com", "sc-analytics.appspot.com",
            "ads.twitter.com", "ads-api.twitter.com", "ads-twitter.com", "static.ads-twitter.com",
            "ads-bidder-api.twitter.com", "analytics.twitter.com",
            "ads.x.com", "ads-api.x.com", "analytics.x.com",
            "ads.linkedin.com", "px.ads.linkedin.com", "px4.ads.linkedin.com",
            "ads.pinterest.com", "trk.pinterest.com", "log.pinterest.com", "ct.pinterest.com", "analytics.pinterest.com",
            "ads.reddit.com", "alb.reddit.com", "events.reddit.com", "d.reddit.com",
            "events.redditmedia.com", "pixel.redditmedia.com", "w3-reporting.reddit.com",
            "ads.yahoo.com", "analytics.yahoo.com"
    };

    private static final String[] OEM_TELEMETRY_DOMAINS = {
            // Samsung
            "samsungads.com", "config.samsungads.com", "events.samsungads.com", "smetrics.samsung.com",
            "ad.samsungadhub.com", "samsungadhub.com", "ads.samsung.com", "metrics.samsung.com",
            // Xiaomi / Redmi / Poco (MIUI / HyperOS)
            "tracking.miui.com", "tracking.india.miui.com", "tracking.intl.miui.com",
            "adv.sec.miui.com", "adv.sec.intl.miui.com",
            "data.mistat.xiaomi.com", "data.mistat.india.xiaomi.com", "data.mistat.intl.xiaomi.com",
            "mistat.xiaomi.com", "ad.xiaomi.com", "ad.intl.xiaomi.com",
            "sdkconfig.ad.xiaomi.com", "sdkconfig.ad.intl.xiaomi.com",
            "api.ad.xiaomi.com", "api.ad.intl.xiaomi.com", "globalapi.ad.xiaomi.com",
            "new.api.ad.xiaomi.com", "log.avlyun.com",
            // Oppo / Realme / OnePlus (HeyTap)
            "ads.heytapmobi.com", "adx.ads.heytapmobi.com", "uapi.ads.heytapmobi.com",
            "adx.ads.oppomobile.com", "data.ads.oppomobile.com", "data-ads.oppomobile.com",
            "adsfs.oppomobile.com", "ck.ads.oppomobile.com", "i.ads.oppomobile.com",
            "bdapi-ads.realmemobile.com", "bdapi-in-ads.realmemobile.com",
            "open.oneplus.net", "analytics.oneplus.cn",
            // Vivo
            "adlog.vivo.com.cn", "adreq.vivo.com.cn", "adsdk.vivo.com.cn",
            "adsstatic.vivo.com.cn", "adxlog.vivo.com.cn", "st-sdk.vivo.com.cn",
            // Transsion (Tecno / Infinix / itel)
            "ad.transsion.com", "ads.shalltry.com", "api.shalltry.com", "log.shalltry.com", "metrics.shalltry.com",
            // Huawei / Apple / Microsoft
            "metrics.data.hicloud.com", "logservice.hicloud.com",
            "metrics.icloud.com", "iadsdk.apple.com", "advertising.apple.com",
            "events.data.microsoft.com", "vortex.data.microsoft.com", "telemetry.microsoft.com", "log.umsns.com"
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
            // Honor narrow feed allow exceptions (e.g. @@||5471782.fls.doubleclick.net^|)
            // before walking up to a broader parent ad domain.
            if (feed.allow.contains(key)) return Kind.UNKNOWN;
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
