package app.shielddns;

import android.app.job.JobParameters;
import android.app.job.JobService;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FilterJob extends JobService {
    private AtomicBoolean stopped;
    @Override public boolean onStartJob(JobParameters params) {
        if (!FilterUpdates.automatic(this)) return false;
        if (android.os.Build.VERSION.SDK_INT<28) {
            android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
            android.net.NetworkCapabilities cap=cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (cap==null || !cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) return false;
        }
        AtomicBoolean token=new AtomicBoolean();
        stopped=token;
        return FilterUpdates.refresh(this,() -> {
            if (!token.get()) jobFinished(params,false);
        },token);
    }
    @Override public boolean onStopJob(JobParameters params) {
        if (stopped!=null) stopped.set(true);
        return FilterUpdates.automatic(this);
    }
}
