package app.shielddns;

import android.content.Intent;
import android.net.VpnService;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Android Quick Settings Tile so users can toggle ShieldDNS from the notification shade.
 */
public final class ShieldTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTileState();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (DnsVpnService.isRunning()) {
            Intent stop = new Intent(this, DnsVpnService.class);
            stop.setAction(DnsVpnService.ACTION_STOP);
            startService(stop);
        } else {
            Intent prep = VpnService.prepare(this);
            if (prep != null || !SettingsStore.isDisclosureAccepted(this)) {
                Intent open = new Intent(this, MainActivity.class);
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, open,
                            android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
                } else {
                    startActivityAndCollapse(open);
                }
            } else {
                Intent start = new Intent(this, DnsVpnService.class);
                start.setAction(DnsVpnService.ACTION_START);
                startForegroundService(start);
            }
        }
        updateTileState();
    }

    private void updateTileState() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean active = DnsVpnService.isRunning();
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("ShieldDNS");
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(active ? "Protected" : "Paused");
        }
        tile.updateTile();
    }
}
