package app.shielddns;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * Battery-safe remote blocklist updater with ETag conditional requests,
 * streaming GZIP storage, Essential-domain safety filtering, and JobScheduler sync.
 */
public final class BlocklistUpdater {

    private static final int JOB_ID = 4201;
    private static final long PERIODIC_MS = 24L * 60L * 60L * 1000L; // 24 hours
    private static final int MAX_DOMAINS_PER_LIST = 65_000;

    private static final String PREFS = "shielddns_blocklist_meta";
    private static final String KEY_LAST_SYNC = "last_sync_ms";
    private static final String KEY_ETAG_ADS = "etag_ads";
    private static final String KEY_ETAG_TRACKERS = "etag_trackers";

    private static final String[] ADS_URLS = {
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/domains/light.txt",
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml&showintro=0&mimetype=plaintext"
    };

    private static final String[] TRACKER_URLS = {
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/domains/native.samsung.txt",
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/domains/native.xiaomi.txt",
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/domains/native.winoffice.txt"
    };

    public static final class SyncResult {
        public final boolean success;
        public final boolean changed;
        public final int totalRemoteDomains;
        public final String message;

        public SyncResult(boolean success, boolean changed, int totalRemoteDomains, String message) {
            this.success = success;
            this.changed = changed;
            this.totalRemoteDomains = totalRemoteDomains;
            this.message = message;
        }
    }

    private BlocklistUpdater() {}

    public static File getAdsFile(Context ctx) {
        return new File(getListDir(ctx), "remote_ads.txt.gz");
    }

    public static File getTrackersFile(Context ctx) {
        return new File(getListDir(ctx), "remote_trackers.txt.gz");
    }

    private static File getListDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "blocklists");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static long getLastUpdatedMs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_SYNC, 0L);
    }

    public static void scheduleAutoUpdate(Context ctx, boolean enabled) {
        JobScheduler js = (JobScheduler) ctx.getApplicationContext().getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        if (!enabled) {
            js.cancel(JOB_ID);
            return;
        }
        JobInfo existing = js.getPendingJob(JOB_ID);
        if (existing != null) return;

        ComponentName cn = new ComponentName(ctx.getApplicationContext(), BlocklistSyncJobService.class);
        JobInfo job = new JobInfo.Builder(JOB_ID, cn)
                .setPeriodic(PERIODIC_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build();
        js.schedule(job);
    }

    public static SyncResult updateNow(Context ctx, boolean force) {
        Context app = ctx.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        boolean adsUpdated = false;
        boolean trackersUpdated = false;
        boolean anyOk = false;

        // 1. Sync Ads list (primary + fallback)
        String prevAdsEtag = force ? null : sp.getString(KEY_ETAG_ADS, null);
        for (String url : ADS_URLS) {
            FetchOutcome out = fetchToGzip(url, getAdsFile(app), prevAdsEtag, false);
            if (out.status == FetchStatus.UPDATED) {
                if (out.etag != null) sp.edit().putString(KEY_ETAG_ADS, out.etag).apply();
                adsUpdated = true;
                anyOk = true;
                break;
            } else if (out.status == FetchStatus.NOT_MODIFIED) {
                anyOk = true;
                break;
            }
        }

        // 2. Sync Trackers list (merge native OEM/OS tracker lists)
        Set<String> mergedTrackers = new HashSet<>(2048);
        boolean trackerFetchOk = false;
        for (String url : TRACKER_URLS) {
            if (fetchIntoSet(url, mergedTrackers)) {
                trackerFetchOk = true;
            }
        }
        if (trackerFetchOk && !mergedTrackers.isEmpty()) {
            if (writeGzipAtomic(getTrackersFile(app), mergedTrackers)) {
                trackersUpdated = true;
                anyOk = true;
            }
        }

        if (!anyOk) {
            return new SyncResult(false, false, 0, "Could not reach blocklist servers");
        }

        sp.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply();
        DnsVpnService.reloadBlocklists();

        BlocklistManager mgr = new BlocklistManager(app);
        int remoteCount = mgr.getRemoteRuleCount();
        boolean changed = adsUpdated || trackersUpdated;
        String msg = changed
                ? String.format(Locale.US, "Updated %,d rules", mgr.getTotalRuleCount())
                : "Blocklists are up to date";
        return new SyncResult(true, changed, remoteCount, msg);
    }

    private enum FetchStatus { UPDATED, NOT_MODIFIED, FAILED }

    private static final class FetchOutcome {
        final FetchStatus status;
        final String etag;
        FetchOutcome(FetchStatus status, String etag) { this.status = status; this.etag = etag; }
    }

    private static FetchOutcome fetchToGzip(String urlStr, File dest, String etag, boolean append) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "ShieldDNS/2.4 Android");
            if (etag != null && !etag.isEmpty() && dest.exists() && dest.length() > 0) {
                conn.setRequestProperty("If-None-Match", etag);
            }
            int code = conn.getResponseCode();
            if (code == 304) {
                return new FetchOutcome(FetchStatus.NOT_MODIFIED, etag);
            }
            if (code != 200) {
                return new FetchOutcome(FetchStatus.FAILED, null);
            }

            Set<String> domains = new HashSet<>(8192);
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null && domains.size() < MAX_DOMAINS_PER_LIST) {
                    String parsed = parseDomainLine(line);
                    if (parsed != null && !DomainClassifier.isEssential(parsed)) {
                        domains.add(parsed);
                    }
                }
            }
            if (domains.isEmpty()) return new FetchOutcome(FetchStatus.FAILED, null);
            if (!writeGzipAtomic(dest, domains)) return new FetchOutcome(FetchStatus.FAILED, null);
            return new FetchOutcome(FetchStatus.UPDATED, conn.getHeaderField("ETag"));
        } catch (Exception ignored) {
            return new FetchOutcome(FetchStatus.FAILED, null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean fetchIntoSet(String urlStr, Set<String> out) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "ShieldDNS/2.4 Android");
            if (conn.getResponseCode() != 200) return false;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null && out.size() < MAX_DOMAINS_PER_LIST) {
                    String parsed = parseDomainLine(line);
                    if (parsed != null && !DomainClassifier.isEssential(parsed)) {
                        out.add(parsed);
                    }
                }
            }
            return true;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean writeGzipAtomic(File dest, Set<String> domains) {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(
                new GZIPOutputStream(new FileOutputStream(tmp)), StandardCharsets.UTF_8))) {
            for (String d : domains) {
                bw.write(d);
                bw.newLine();
            }
            bw.flush();
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
        if (dest.exists()) dest.delete();
        return tmp.renameTo(dest);
    }

    /**
     * Parses plain domains, hosts-file lines (0.0.0.0 domain.com), and AdBlock rules (||domain.com^).
     */
    private static String parseDomainLine(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toLowerCase(Locale.US);
        if (s.isEmpty() || s.startsWith("#") || s.startsWith("!") || s.startsWith("[")) return null;

        int comment = s.indexOf('#');
        if (comment >= 0) s = s.substring(0, comment).trim();
        if (s.isEmpty()) return null;

        // AdBlock format: ||example.com^
        if (s.startsWith("||")) {
            s = s.substring(2);
            int caret = s.indexOf('^');
            if (caret >= 0) s = s.substring(0, caret);
        }

        // Hosts format: 0.0.0.0 example.com or 127.0.0.1 example.com
        if (s.startsWith("0.0.0.0 ") || s.startsWith("127.0.0.1 ") || s.startsWith("0.0.0.0\t") || s.startsWith("127.0.0.1\t")) {
            String[] parts = s.split("\\s+");
            if (parts.length < 2) return null;
            s = parts[1];
        }

        if (s.equals("localhost") || s.equals("localhost.localdomain") || !s.contains(".")) return null;
        if (s.contains("/") || s.contains("*") || s.contains(" ") || s.length() > 253) return null;
        return s;
    }
}
