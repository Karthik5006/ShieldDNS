package app.shielddns;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * Battery-safe background JobService for daily Wi-Fi blocklist updates.
 */
public final class BlocklistSyncJobService extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            BlocklistUpdater.SyncResult res = BlocklistUpdater.updateNow(this, false);
            jobFinished(params, !res.success);
        }, "ShieldDNS-Sync").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
