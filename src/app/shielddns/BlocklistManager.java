package app.shielddns;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

/**
 * Expanded, categorized suffix-matching local + remote blocklist engine
 * with user custom block/allow overrides and atomic remote-list reloads.
 */
public final class BlocklistManager {

    private static final String PREFS = "shielddns_rules";
    private static final String KEY_USER_BLOCK = "user_blocked";
    private static final String KEY_USER_ALLOW = "user_allowed";

    private static final String[] ADS_DOMAINS = {
            // Google & YouTube ad networks
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com", "tpc.googlesyndication.com",
            "ads.google.com", "admob.com", "ads.youtube.com", "imasdk.googleapis.com",
            // Amazon & retail ads
            "amazon-adsystem.com", "aax.amazon-adsystem.com", "mads.amazon-adsystem.com",
            "fls-na.amazon.com", "advertising.amazon.com",
            // Mobile ad SDKs & mediation
            "unityads.unity3d.com", "cdp.cloud.unity3d.com", "config.unityads.unity3d.com",
            "applovin.com", "applvn.com", "d.applovin.com", "rt.applovin.com",
            "vungle.com", "ads.api.vungle.com", "events.api.vungle.com",
            "ironsrc.com", "isprog.com", "supersonicads.com", "ssacdn.com",
            "inmobi.com", "inmobicdn.net", "chartboost.com", "mopub.com",
            "adcolony.com", "adc3-launch.adcolony.com", "startappservice.com", "startappexchange.com",
            "pangle.io", "pangolin-sdk-toutiao.com", "sf16-fe-tos-sg.i18n-pglstatp.com",
            "mintegral.com", "rayjump.com", "liftoff.io", "fyber.com", "inner-active.mobi",
            "smaato.net", "moloco.com", "bidmachine.io", "ogury.com", "ogury.io",
            "bigo.sg", "bigoads.com", "digitalturbine.com", "fyber.com", "verve.com",
            // Programmatic exchanges & native ads
            "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "mgid.com",
            "pubmatic.com", "rubiconproject.com", "openx.net", "adnxs.com", "casalemedia.com",
            "smartadserver.com", "advertising.com", "adroll.com", "mediavine.com",
            "bidswitch.net", "sharethrough.com", "triplelift.com", "indexww.com",
            "3lift.com", "spotxchange.com", "teads.tv", "yieldmo.com", "media.net",
            "adtech.de", "adform.net", "revcontent.com", "zemanta.com", "zedo.com",
            "propellerads.com", "popads.net", "popcash.net", "exoclick.com",
            "juicyads.com", "adsterra.com", "adblade.com", "adzerk.net", "buysellads.com",
            "carbonads.com", "doubleverify.com", "moatads.com", "adsafeprotected.com",
            "serving-sys.com", "sizmek.com", "flashtalking.com", "innovid.com",
            "springserve.com", "freewheel.tv", "fwmrm.net", "aniview.com", "connatix.com",
            "colombiaonline.com", "ade.clmbtech.com", "timesinternet.in", "adgebra.co.in",
            "jioads.akamaized.net", "mercury.jio.com", "ads.hotstar.com", "bifrost-api.hotstar.com"
    };

    private static final String[] TRACKER_DOMAINS = {
            // Analytics & attribution
            "google-analytics.com", "analytics.google.com", "app-measurement.com",
            "firebase-settings.crashlytics.com", "crashlyticsreports-pa.googleapis.com",
            "firebaselogging-pa.googleapis.com", "adjust.com", "app.adjust.com",
            "appsflyer.com", "t.appsflyer.com", "inapps.appsflyer.com",
            "branch.io", "api2.branch.io", "bnc.lt", "singular.net", "kochava.com",
            "mixpanel.com", "api.mixpanel.com", "amplitude.com", "api.amplitude.com",
            "flurry.com", "data.flurry.com", "scorecardresearch.com", "quantserve.com",
            "comscore.com", "chartbeat.net", "hotjar.com", "fullstory.com",
            "segment.io", "api.segment.io", "segment.com", "rudderstack.com",
            "braze.com", "braze.eu", "clevertap-prod.com", "wzrkt.com",
            "moengage.com", "onesignal.com", "webengage.com", "netcorecloud.com",
            "leanplum.com", "swrve.com", "urbanairship.com", "airship.com",
            "bugsnag.com", "sentry.io", "newrelic.com", "mobile-collector.newrelic.com",
            "datadoghq.com", "instabug.com", "posthog.com", "statsigapi.net",
            "heapanalytics.com", "pendo.io", "snowplowanalytics.com",
            // Data brokers & DMPs
            "omtrdc.net", "demdex.net", "everesttech.net", "bluekai.com", "krxd.net",
            "exelator.com", "rlcdn.com", "tapad.com", "lotame.com", "liveramp.com",
            "crwdcntrl.net", "agkn.com", "mathtag.com", "turn.com", "eyeota.net",
            "pippio.com", "id5-sync.com", "adsrvr.org", "liadm.com"
    };

    private static final String[] SOCIAL_TRACKER_DOMAINS = {
            "an.facebook.com", "ads.facebook.com", "pixel.facebook.com", "graph.facebook.com",
            "ads.tiktok.com", "analytics.tiktok.com", "log-va.tiktokv.com", "mon-va.tiktokv.com",
            "mcs-va.tiktokv.com", "ads.snapchat.com", "tr.snapchat.com", "sc-analytics.appspot.com",
            "ads.twitter.com", "ads-api.twitter.com", "analytics.twitter.com",
            "ads.linkedin.com", "px.ads.linkedin.com", "ads.pinterest.com", "trk.pinterest.com",
            "ads.reddit.com", "events.redditmedia.com", "ads.yahoo.com", "analytics.yahoo.com",
            "ads.instagram.com", "logging.instagram.com"
    };

    private static final String[] OEM_TELEMETRY_DOMAINS = {
            "samsungads.com", "smetrics.samsung.com", "ad.samsungadhub.com", "gpm.samsungqbe.com",
            "tracking.miui.com", "data.mistat.xiaomi.com", "sdkconfig.ad.xiaomi.com",
            "api.ad.xiaomi.com", "globalapi.ad.xiaomi.com", "tracking.intl.miui.com",
            "metrics.data.hicloud.com", "logservice.hicloud.com", "grs.hicloud.com",
            "ads.heytapmobi.com", "adx.ads.oppomobile.com", "data.ads.oppomobile.com",
            "open.oneplus.net", "metrics.icloud.com", "iadsdk.apple.com", "advertising.apple.com",
            "events.data.microsoft.com", "vortex.data.microsoft.com", "telemetry.microsoft.com",
            "log.umsns.com", "logs.netflix.com", "ichnaea.netflix.com"
    };

    private final Context appContext;
    private final Set<String> builtinAds = new HashSet<>(Arrays.asList(ADS_DOMAINS));
    private final Set<String> builtinTrackers = new HashSet<>(Arrays.asList(TRACKER_DOMAINS));
    private final Set<String> socialSet = new HashSet<>(Arrays.asList(SOCIAL_TRACKER_DOMAINS));
    private final Set<String> oemSet = new HashSet<>(Arrays.asList(OEM_TELEMETRY_DOMAINS));

    // Atomically swapped when remote blocklists finish updating
    private volatile Set<String> remoteAds = Collections.emptySet();
    private volatile Set<String> remoteTrackers = Collections.emptySet();

    private final Set<String> userBlocked = ConcurrentHashMap.newKeySet();
    private final Set<String> userAllowed = ConcurrentHashMap.newKeySet();
    private final SharedPreferences prefs;

    private volatile boolean blockAds = true;
    private volatile boolean blockTrackers = true;
    private volatile boolean blockSocial = true;
    private volatile boolean blockOem = true;

    public BlocklistManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        userBlocked.addAll(prefs.getStringSet(KEY_USER_BLOCK, Collections.emptySet()));
        userAllowed.addAll(prefs.getStringSet(KEY_USER_ALLOW, Collections.emptySet()));
        reloadRemoteLists();
    }

    public void setCategories(boolean ads, boolean trackers, boolean social, boolean oem) {
        this.blockAds = ads;
        this.blockTrackers = trackers;
        this.blockSocial = social;
        this.blockOem = oem;
    }

    public void reloadRemoteLists() {
        remoteAds = loadGzipDomainSet(BlocklistUpdater.getAdsFile(appContext));
        remoteTrackers = loadGzipDomainSet(BlocklistUpdater.getTrackersFile(appContext));
    }

    private Set<String> loadGzipDomainSet(File file) {
        if (file == null || !file.exists() || file.length() == 0) {
            return Collections.emptySet();
        }
        Set<String> set = new HashSet<>(4096);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new FileInputStream(file)), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String d = line.trim();
                if (!d.isEmpty()) set.add(d);
            }
        } catch (Exception ignored) {
            return Collections.emptySet();
        }
        return set;
    }

    public int getTotalRuleCount() {
        return builtinAds.size() + builtinTrackers.size() + socialSet.size() + oemSet.size()
                + remoteAds.size() + remoteTrackers.size() + userBlocked.size();
    }

    public int getRemoteRuleCount() {
        return remoteAds.size() + remoteTrackers.size();
    }

    public Set<String> getUserBlocked() { return new HashSet<>(userBlocked); }
    public Set<String> getUserAllowed() { return new HashSet<>(userAllowed); }

    public void addBlockedDomain(String raw) {
        String d = normalize(raw);
        if (d.isEmpty()) return;
        userAllowed.remove(d);
        userBlocked.add(d);
        save();
    }

    public void addAllowedDomain(String raw) {
        String d = normalize(raw);
        if (d.isEmpty()) return;
        userBlocked.remove(d);
        userAllowed.add(d);
        save();
    }

    public void removeCustomRule(String raw) {
        String d = normalize(raw);
        userBlocked.remove(d);
        userAllowed.remove(d);
        save();
    }

    public boolean isKnownAdDomain(String normalizedDomain) {
        return matchesSet(normalizedDomain, builtinAds) || matchesSet(normalizedDomain, remoteAds);
    }

    public boolean isKnownTrackerDomain(String normalizedDomain) {
        return matchesSet(normalizedDomain, builtinTrackers)
                || matchesSet(normalizedDomain, socialSet)
                || matchesSet(normalizedDomain, oemSet)
                || matchesSet(normalizedDomain, remoteTrackers);
    }

    public DomainClassifier.Category classify(String domain) {
        return DomainClassifier.classify(domain, this);
    }

    public boolean isBlocked(String domain) {
        String d = normalize(domain);
        if (d.isEmpty()) return false;
        if (matchesSet(d, userAllowed)) return false;
        if (matchesSet(d, userBlocked)) return true;
        if (blockAds && (matchesSet(d, builtinAds) || matchesSet(d, remoteAds))) return true;
        if (blockTrackers && (matchesSet(d, builtinTrackers) || matchesSet(d, remoteTrackers))) return true;
        if (blockSocial && matchesSet(d, socialSet)) return true;
        if (blockOem && matchesSet(d, oemSet)) return true;
        return false;
    }

    private boolean matchesSet(String domain, Set<String> set) {
        if (set == null || set.isEmpty()) return false;
        String cur = domain;
        while (true) {
            if (set.contains(cur)) return true;
            int dot = cur.indexOf('.');
            if (dot < 0 || dot + 1 >= cur.length()) return false;
            cur = cur.substring(dot + 1);
        }
    }

    private void save() {
        prefs.edit()
                .putStringSet(KEY_USER_BLOCK, new HashSet<>(userBlocked))
                .putStringSet(KEY_USER_ALLOW, new HashSet<>(userAllowed))
                .apply();
    }

    public static String normalize(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.US);
        if (s.startsWith("http://")) s = s.substring(7);
        if (s.startsWith("https://")) s = s.substring(8);
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
