package app.shielddns;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Single source of truth for ShieldDNS persisted settings.
 */
public final class SettingsStore {

    private static final String PREFS = "shielddns_config";
    private static final String KEY_PRESET_ID = "preset_id";
    private static final String KEY_USE_DOH = "use_doh";
    private static final String KEY_BLOCK_ADS = "block_ads";
    private static final String KEY_BLOCK_SOCIAL = "block_social";
    private static final String KEY_BLOCK_OEM = "block_oem";
    private static final String KEY_CACHE_ENABLED = "cache_enabled";
    private static final String KEY_AUTO_BOOT = "auto_boot";
    private static final String KEY_CUSTOM_IP = "custom_ip";
    private static final String KEY_CUSTOM_DOH = "custom_doh";
    private static final String KEY_BYPASSED_APPS = "bypassed_apps";
    private static final String KEY_DISCLOSURE_ACCEPTED = "disclosure_accepted";

    public static final class Config {
        public String presetId = "adguard";
        public boolean useDoh = true;
        public boolean blockAds = true;
        public boolean blockTrackers = true;
        public boolean blockSocial = true;
        public boolean blockOem = true;
        public boolean blockXray = true;
        public boolean showActivity = true;
        public boolean cacheEnabled = true;
        public boolean autoStartOnBoot = false;
        public String customIp = "";
        public String customDoh = "";
        public Set<String> bypassedApps = new HashSet<>();
    }

    private SettingsStore() {}

    public static Config load(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Config c = new Config();
        c.presetId = sp.getString(KEY_PRESET_ID, "adguard");
        c.useDoh = sp.getBoolean(KEY_USE_DOH, true);
        c.blockAds = sp.getBoolean(KEY_BLOCK_ADS, true);
        c.blockTrackers = sp.getBoolean("block_trackers",c.blockAds);
        c.blockSocial = sp.getBoolean(KEY_BLOCK_SOCIAL, true);
        c.blockOem = sp.getBoolean(KEY_BLOCK_OEM, true);
        c.blockXray = sp.getBoolean("block_prime_xray", true);
        c.showActivity = sp.getBoolean("show_activity", true);
        c.cacheEnabled = sp.getBoolean(KEY_CACHE_ENABLED, true);
        c.autoStartOnBoot = sp.getBoolean(KEY_AUTO_BOOT, false);
        c.customIp = sp.getString(KEY_CUSTOM_IP, "");
        c.customDoh = sp.getString(KEY_CUSTOM_DOH, "");
        if ("custom".equals(c.presetId)) {
            boolean hasDoh = InputChecks.https(c.customDoh);
            boolean hasIp = InputChecks.ipv4(c.customIp);
            if (hasDoh != hasIp) c.useDoh = hasDoh;
        }
        c.bypassedApps = new HashSet<>(sp.getStringSet(KEY_BYPASSED_APPS, Collections.emptySet()));
        return c;
    }

    public static void save(Context ctx, Config c) {
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_PRESET_ID, c.presetId)
                .putBoolean(KEY_USE_DOH, c.useDoh)
                .putBoolean(KEY_BLOCK_ADS, c.blockAds)
                .putBoolean("block_trackers", c.blockTrackers)
                .putBoolean(KEY_BLOCK_SOCIAL, c.blockSocial)
                .putBoolean(KEY_BLOCK_OEM, c.blockOem)
                .putBoolean("block_prime_xray", c.blockXray)
                .putBoolean("show_activity", c.showActivity)
                .putBoolean(KEY_CACHE_ENABLED, c.cacheEnabled)
                .putBoolean(KEY_AUTO_BOOT, c.autoStartOnBoot)
                .putString(KEY_CUSTOM_IP, c.customIp != null ? c.customIp.trim() : "")
                .putString(KEY_CUSTOM_DOH, c.customDoh != null ? c.customDoh.trim() : "")
                .putStringSet(KEY_BYPASSED_APPS, new HashSet<>(c.bypassedApps))
                .apply();
    }

    public static boolean isDisclosureAccepted(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_DISCLOSURE_ACCEPTED, false);
    }

    public static void setDisclosureAccepted(Context ctx) {
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DISCLOSURE_ACCEPTED, true).apply();
    }
}
