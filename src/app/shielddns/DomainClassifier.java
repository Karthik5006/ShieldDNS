package app.shielddns;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Classifies domains into Ads, Trackers, Essential, or Unknown and provides
 * human-readable breakage warnings before blocking essential infrastructure domains.
 */
public final class DomainClassifier {

    public enum Category {
        ADS("Ad", UiTheme.RED),
        TRACKER("Tracker", UiTheme.AMBER),
        ESSENTIAL("Essential", UiTheme.SKY),
        UNKNOWN("Unknown", UiTheme.TEXT_SECONDARY);

        public final String label;
        public final int color;

        Category(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    public static final class EssentialWarning {
        public final String title;
        public final String detail;

        public EssentialWarning(String title, String detail) {
            this.title = title;
            this.detail = detail;
        }
    }

    private static final Map<String, EssentialWarning> ESSENTIAL_RULES = new HashMap<>();

    private static final Set<String> AD_SUBDOMAIN_PREFIXES = new HashSet<>(Arrays.asList(
            "ads", "ad", "adserver", "adservice", "adx", "adnxs", "pagead", "pagead2",
            "doubleclick", "pubads", "securepubads", "adsdk", "adsystem", "ssp", "dsp"
    ));

    private static final Set<String> TRACKER_SUBDOMAIN_PREFIXES = new HashSet<>(Arrays.asList(
            "track", "tracker", "tracking", "telemetry", "metrics", "analytics",
            "pixel", "beacon", "collect", "collector", "stats", "logging", "logs",
            "events", "crashlytics", "app-measurement", "smetrics", "tr", "trk"
    ));

    static {
        EssentialWarning videoCdn = new EssentialWarning(
                "Video Streaming CDN",
                "Blocking this domain may break video playback in YouTube, OTT, or streaming apps.");
        for (String d : new String[]{
                "googlevideo.com", "nflxvideo.net", "nflxso.net", "nflximg.net",
                "hotstar-cdn.net", "hs-cdn.net", "jiocinema.com", "vimeo.com", "vimeocdn.com",
                "twitchcdn.net", "ttvnw.net", "hls.ttvnw.net", "scdn.co", "spotifycdn.com"
        }) ESSENTIAL_RULES.put(d, videoCdn);

        EssentialWarning appAssets = new EssentialWarning(
                "App Images & Media CDN",
                "Blocking this domain may prevent thumbnails, avatars, images, or app assets from loading.");
        for (String d : new String[]{
                "googleusercontent.com", "gstatic.com", "ggpht.com", "ytimg.com",
                "fbcdn.net", "cdninstagram.com", "twimg.com", "mzstatic.com",
                "akamaihd.net", "akamaized.net", "cloudfront.net", "fastly.net",
                "cloudflare.com", "cdnjs.cloudflare.com", "jsdelivr.net", "unpkg.com",
                "azureedge.net", "edgesuite.net", "edgekey.net", "redd.it", "redditstatic.com"
        }) ESSENTIAL_RULES.put(d, appAssets);

        EssentialWarning coreAndroid = new EssentialWarning(
                "Core Android & Google Services",
                "Blocking this domain may break Play Store downloads, sign-in, push notifications, or app updates.");
        for (String d : new String[]{
                "googleapis.com", "mtalk.google.com", "fcm.googleapis.com",
                "android.clients.google.com", "play.googleapis.com", "play.google.com",
                "accounts.google.com", "oauth2.googleapis.com", "connectivitycheck.gstatic.com",
                "clients3.google.com", "clients4.google.com", "www.google.com", "google.com",
                "youtube.com", "m.youtube.com", "youtubei.googleapis.com", "android.com"
        }) ESSENTIAL_RULES.put(d, coreAndroid);

        EssentialWarning authCloud = new EssentialWarning(
                "Sign-In & Cloud Infrastructure",
                "Blocking this domain may break account login, syncing, or core cloud APIs.");
        for (String d : new String[]{
                "apple.com", "icloud.com", "microsoft.com", "live.com", "office.com",
                "login.microsoftonline.com", "auth0.com", "okta.com", "github.com",
                "githubusercontent.com", "amazonaws.com", "s3.amazonaws.com", "firebaseio.com"
        }) ESSENTIAL_RULES.put(d, authCloud);

        EssentialWarning messaging = new EssentialWarning(
                "Messaging & Calling",
                "Blocking this domain may stop messages, voice/video calls, or notifications from delivering.");
        for (String d : new String[]{
                "whatsapp.net", "whatsapp.com", "telegram.org", "t.me",
                "signal.org", "discord.com", "discord.gg", "discordapp.com", "zoom.us"
        }) ESSENTIAL_RULES.put(d, messaging);

        EssentialWarning payments = new EssentialWarning(
                "Payments & Banking",
                "Blocking this domain may cause UPI, card checkouts, or banking logins to fail.");
        for (String d : new String[]{
                "razorpay.com", "paytm.com", "phonepe.com", "npci.org.in",
                "stripe.com", "paypal.com", "billdesk.com", "ccavenue.com", "cashfree.com"
        }) ESSENTIAL_RULES.put(d, payments);
    }

    private DomainClassifier() {}

    public static EssentialWarning getBlockWarning(String rawDomain) {
        String d = BlocklistManager.normalize(rawDomain);
        if (d.isEmpty()) return null;
        String cur = d;
        while (true) {
            EssentialWarning w = ESSENTIAL_RULES.get(cur);
            if (w != null) return w;
            int dot = cur.indexOf('.');
            if (dot < 0 || dot + 1 >= cur.length()) return null;
            cur = cur.substring(dot + 1);
        }
    }

    public static boolean isEssential(String rawDomain) {
        return getBlockWarning(rawDomain) != null;
    }

    public static Category classify(String rawDomain, BlocklistManager manager) {
        String d = BlocklistManager.normalize(rawDomain);
        if (d.isEmpty()) return Category.UNKNOWN;

        if (manager != null) {
            if (manager.isKnownAdDomain(d)) return Category.ADS;
            if (manager.isKnownTrackerDomain(d)) return Category.TRACKER;
        }
        if (isEssential(d)) return Category.ESSENTIAL;

        // Lightweight subdomain heuristics for unknown domains
        int firstDot = d.indexOf('.');
        if (firstDot > 0) {
            String firstLabel = d.substring(0, firstDot).toLowerCase(Locale.US);
            if (AD_SUBDOMAIN_PREFIXES.contains(firstLabel)) return Category.ADS;
            if (TRACKER_SUBDOMAIN_PREFIXES.contains(firstLabel)) return Category.TRACKER;
        }
        return Category.UNKNOWN;
    }
}
