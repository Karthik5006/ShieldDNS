package app.shielddns;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import java.io.*;
import java.net.URL;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;

final class FilterUpdates {
    private static final int JOB_ID=20501;
    private static final ExecutorService worker=new ThreadPoolExecutor(
            0,1,15L,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static final CountDownLatch loaded=new CountDownLatch(1);
    private static final AtomicBoolean started=new AtomicBoolean();
    static final AtomicBoolean updating=new AtomicBoolean();
    private static final CopyOnWriteArraySet<Runnable> listeners=new CopyOnWriteArraySet<>();

    static void listen(Runnable r) { listeners.add(r); }
    static void remove(Runnable r) { listeners.remove(r); }
    private static void changed() {
        main.post(() -> { for (Runnable r:listeners) r.run(); });
    }
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("filters",0); }
    static boolean automatic(Context c) { return prefs(c).getBoolean("automatic",c.getSharedPreferences("shielddns_config",0).getBoolean("auto_update_lists",true)); }
    private static AtomicFile file(Context c) {
        return new AtomicFile(new File(c.getFilesDir(),"lists/domain-pair.gz"));
    }

    static void init(Context context) {
        if (!started.compareAndSet(false,true)) return;
        Context c=context.getApplicationContext();
        worker.execute(() -> {
            try {
                AtomicFile cache=file(c);
                if (cache.getBaseFile().exists() || new File(cache.getBaseFile()+".bak").exists()) {
                    try (InputStream in=cache.openRead()) {
                        FilterData saved=ListSync.read(in).build();
                        saved.validate(FilterData.EMPTY);
                        if (saved.adVersion>=202612170846L && saved.privacyVersion>=202612170837L)
                            DomainCatalog.extra=saved;
                    } catch (IOException ignored) { /* use supplied copy */ }
                }
                File legacy=new File(c.getFilesDir(),"filters-v1.bin");
                if (DomainCatalog.extra==FilterData.EMPTY && legacy.exists()) {
                    try (InputStream in=new AtomicFile(legacy).openRead()) {
                        FilterData old=FilterData.read(in);
                        if (old.adVersion>=202612170846L && old.privacyVersion>=202612170837L)
                            DomainCatalog.extra=old;
                    } catch (IOException ignored) { }
                }
                if (DomainCatalog.extra==FilterData.EMPTY) {
                    try (InputStream in=c.getAssets().open("filters.bin")) {
                        DomainCatalog.extra=FilterData.read(in);
                    }
                }
            } catch (IOException ignored) {
                // The smaller built-in catalog remains available.
            } finally {
                loaded.countDown();
                changed();
            }
        });
        schedule(c);
    }

    static boolean ready() { return loaded.getCount()==0; }
    static void waitForLocalCopy() throws InterruptedException { loaded.await(); }
    static void schedule(Context c) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        if (jobs==null) return;
        jobs.cancel(4201); // Retire the 2.4.0 updater after an in-place upgrade.
        if (!automatic(c)) { jobs.cancel(JOB_ID); return; }
        long daily=TimeUnit.DAYS.toMillis(1);
        JobInfo previous=jobs.getPendingJob(JOB_ID);
        if (previous!=null && previous.getIntervalMillis()==daily && previous.isRequireBatteryNotLow()) return;
        JobInfo.Builder spec=new JobInfo.Builder(JOB_ID,new ComponentName(c,FilterJob.class))
                .setRequiresBatteryNotLow(true).setPersisted(true).setPeriodic(daily);
        if (android.os.Build.VERSION.SDK_INT>=28) {
            spec.setRequiredNetwork(new android.net.NetworkRequest.Builder()
                    .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED).build());
        } else spec.setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED);
        try {
            jobs.schedule(spec.build());
        } catch (IllegalStateException unavailable) {
            // Some OEMs limit scheduled jobs. Manual refresh remains available.
        }
    }

    private static ListSync.Feed fetch(String slug,String title,ListSync.Feed old,AtomicBoolean cancel) throws IOException {
        HttpsURLConnection conn=(HttpsURLConnection)new URL(FilterData.BASE+slug+".txt").openConnection();
        return ListSync.fetch(conn,title,old,cancel);
    }

    static boolean refresh(Context context, Runnable finished, AtomicBoolean cancelled) {
        Context c=context.getApplicationContext();
        init(c);
        if (!updating.compareAndSet(false,true)) return false;
        changed();
        worker.execute(() -> {
            try {
                if (cancelled.get()) return;
                ListSync old=null;
                try { old=ListSync.read(file(c).openRead()); } catch (IOException ignored) { }
                ListSync.Feed ads=fetch("easylist","EasyList",old==null?null:old.ads,cancelled);
                if (cancelled.get()) return;
                ListSync.Feed privacy=fetch("easyprivacy","EasyPrivacy",old==null?null:old.trackers,cancelled);
                if (cancelled.get()) return;
                if (old!=null && ads==old.ads && privacy==old.trackers && old.ads.rules.version==DomainCatalog.extra.adVersion && old.trackers.rules.version==DomainCatalog.extra.privacyVersion) {
                    prefs(c).edit().putBoolean("failed",false).putLong("checked",System.currentTimeMillis()).apply();
                    return;
                }
                ListSync pair=new ListSync(ads,privacy);
                FilterData data=pair.build();
                data.validate(DomainCatalog.extra);
                if (cancelled.get()) return;
                AtomicFile target=file(c);
                FileOutputStream out=target.startWrite();
                try {
                    pair.write(out);
                    if (cancelled.get()) { target.failWrite(out); return; }
                    target.finishWrite(out);
                } catch (IOException | RuntimeException ex) {
                    target.failWrite(out);
                    throw ex;
                }
                DomainCatalog.extra=data;
                prefs(c).edit().putBoolean("failed",false).putLong("checked",System.currentTimeMillis()).putLong("last",System.currentTimeMillis()).apply();
            } catch (IOException | RuntimeException ex) {
                if (!cancelled.get()) prefs(c).edit().putBoolean("failed",true).apply();
            } finally {
                updating.set(false);
                changed();
                main.post(finished);
            }
        });
        return true;
    }
}
