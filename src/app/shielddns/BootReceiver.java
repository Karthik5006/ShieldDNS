package app.shielddns;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        SettingsStore.Config cfg = SettingsStore.load(context);
        if (!cfg.autoStartOnBoot || !SettingsStore.isDisclosureAccepted(context)) return;
        if (VpnService.prepare(context) == null) {
            Intent start = new Intent(context, DnsVpnService.class);
            start.setAction(DnsVpnService.ACTION_START);
            context.startForegroundService(start);
        }
    }
}
