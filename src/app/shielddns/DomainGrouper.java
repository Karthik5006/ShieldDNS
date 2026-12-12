package app.shielddns;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hybrid Attribution & Grouping Engine:
 * 1. Uses real Android kernel UID -> App Name when available (API 29+ getConnectionOwnerUid).
 * 2. Falls back to Service/Brand fingerprinting (Hotstar, Netflix, Google Ads, Meta, OEM, etc.)
 *    when Android's shared system resolver (netd / UID 1051) originates the UDP socket.
 * 3. Falls back to clean root domain (eTLD+1) grouping for unknown domains.
 */
public final class DomainGrouper {

    private final PackageManager pm;
    private final ConcurrentHashMap<Integer, String> uidNameCache = new ConcurrentHashMap<>();

    public DomainGrouper(Context context) {
        this.pm = context.getApplicationContext().getPackageManager();
    }

    public String resolveGroup(int uid, String domain) {
        // Layer 1: Exact App attribution from kernel UID (skip root=0, system=1000, netd/dns=1051)
        if (uid >= 10000) {
            String cached = uidNameCache.get(uid);
            if (cached != null) return cached;
            String appName = lookupAppNameForUid(uid);
            if (appName != null && !appName.isEmpty()) {
                uidNameCache.put(uid, appName);
                return appName;
            }
        }
        // Layer 2: Brand & Service attribution
        return classifyByDomain(domain);
    }

    private String lookupAppNameForUid(int uid) {
        try {
            String[] pkgs = pm.getPackagesForUid(uid);
            if (pkgs != null && pkgs.length > 0) {
                ApplicationInfo ai = pm.getApplicationInfo(pkgs[0], 0);
                CharSequence lbl = pm.getApplicationLabel(ai);
                if (lbl != null && lbl.length() > 0) {
                    return lbl.toString();
                }
                return pkgs[0];
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static String classifyByDomain(String rawDomain) {
        if (rawDomain == null || rawDomain.isEmpty()) return "System & Network";
        String d = rawDomain.toLowerCase(Locale.US);

        // Streaming & Entertainment Apps
        if (d.contains("hotstar") || d.contains("jiohotstar") || d.contains("jiocinema") || d.contains("viacom18")) {
            return "JioHotstar";
        }
        if (d.contains("netflix") || d.contains("nflxvideo") || d.contains("nflxso") || d.contains("nflximg")) {
            return "Netflix";
        }
        if (d.contains("youtube") || d.contains("googlevideo") || d.contains("ytimg")) {
            return "YouTube";
        }
        if (d.contains("spotify") || d.contains("scdn.co")) {
            return "Spotify";
        }
        if (d.contains("primevideo") || d.contains("aiv-cdn") || d.contains("aiv-delivery")) {
            return "Prime Video";
        }

        // Google Ads, Analytics & Telemetry
        if (d.contains("doubleclick") || d.contains("googlesyndication") || d.contains("googleadservices")
                || d.contains("adservice.google") || d.contains("admob") || d.contains("app-measurement")
                || d.contains("crashlytics") || d.contains("google-analytics") || d.contains("analytics.google")
                || d.contains("firebase")) {
            return "Google Ads & Analytics";
        }

        // Meta (Facebook / Instagram / WhatsApp)
        if (d.contains("facebook") || d.contains("fbcdn") || d.contains("fbsbx")
                || d.contains("instagram") || d.contains("whatsapp") || d.contains("meta.com")) {
            return "Meta (FB / IG / WA)";
        }

        // Snapchat, TikTok, X, Reddit
        if (d.contains("snapchat") || d.contains("sc-cdn") || d.contains("sc-analytics")) {
            return "Snapchat";
        }
        if (d.contains("tiktok") || d.contains("byteoversea") || d.contains("bytedance") || d.contains("pangle")) {
            return "TikTok / ByteDance";
        }
        if (d.contains("twitter") || d.contains("twimg") || d.endsWith(".x.com") || d.equals("x.com")) {
            return "X (Twitter)";
        }
        if (d.contains("reddit")) {
            return "Reddit";
        }

        // Amazon & Shopping
        if (d.contains("amazon-adsystem")) {
            return "Amazon Ads";
        }
        if (d.contains("amazon.") || d.contains("flipkart") || d.contains("myntra")) {
            return "Shopping & Retail";
        }

        // Mobile Ad & Attribution SDKs
        if (d.contains("applovin") || d.contains("applvn") || d.contains("unity3d") || d.contains("vungle")
                || d.contains("ironsrc") || d.contains("inmobi") || d.contains("chartboost")
                || d.contains("adcolony") || d.contains("startapp") || d.contains("criteo")
                || d.contains("taboola") || d.contains("outbrain") || d.contains("pubmatic")
                || d.contains("rubiconproject") || d.contains("openx") || d.contains("adnxs")
                || d.contains("adjust.com") || d.contains("appsflyer") || d.contains("branch.io")
                || d.contains("mixpanel") || d.contains("amplitude") || d.contains("flurry")
                || d.contains("clevertap") || d.contains("moengage") || d.contains("braze")
                || d.contains("onesignal") || d.contains("scorecardresearch") || d.contains("comscore")) {
            return "Mobile Ad & Tracker SDKs";
        }

        // OEM / Device Telemetry
        if (d.contains("samsung") || d.contains("xiaomi") || d.contains("miui") || d.contains("hicloud")
                || d.contains("oppomobile") || d.contains("heytapmobi") || d.contains("oneplus")
                || d.contains("icloud") || d.contains("apple.com") || d.contains("microsoft.com")) {
            return "Device & OS Telemetry";
        }

        // Google Core Services
        if (d.contains("google") || d.contains("gstatic") || d.contains("gvt1") || d.contains("gvt2")) {
            return "Google Services";
        }

        // Fallback: clean root domain (eTLD+1)
        return extractRootDomain(d);
    }

    public static String extractRootDomain(String domain) {
        String[] parts = domain.split("\\.");
        if (parts.length <= 2) return domain;
        String last = parts[parts.length - 1];
        String secondLast = parts[parts.length - 2];
        // Handle 2-part ccTLDs like .co.in, .co.uk, .com.au
        if (last.length() == 2 && (secondLast.equals("co") || secondLast.equals("com")
                || secondLast.equals("org") || secondLast.equals("net") || secondLast.equals("in"))) {
            if (parts.length >= 3) {
                return parts[parts.length - 3] + "." + secondLast + "." + last;
            }
        }
        return secondLast + "." + last;
    }
}
