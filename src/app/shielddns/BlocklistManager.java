package app.shielddns;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Categorized, fast suffix-matching local blocklist + user custom block/allow overrides.
 */
public final class BlocklistManager {

    private static final String PREFS = "shielddns_rules";
    private static final String KEY_USER_BLOCK = "user_blocked";
    private static final String KEY_USER_ALLOW = "user_allowed";

    private final Set<String> userBlocked = ConcurrentHashMap.newKeySet();
    private final Set<String> userAllowed = ConcurrentHashMap.newKeySet();
    private final SharedPreferences prefs;

    public BlocklistManager(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        userBlocked.addAll(prefs.getStringSet(KEY_USER_BLOCK, Collections.emptySet()));
        userAllowed.addAll(prefs.getStringSet(KEY_USER_ALLOW, Collections.emptySet()));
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

    boolean explicitlyAllowed(String domain) {
        return Boolean.FALSE.equals(DomainRules.lookup(domain,userAllowed,userBlocked));
    }

    public boolean isBlocked(String domain,DomainCatalog.Kind kind, SettingsStore.Config cfg) {
        String d = normalize(domain);
        if (d.isEmpty()) return false;
        Boolean custom = DomainRules.lookup(d,userAllowed,userBlocked);
        if (custom != null) return custom;
        if (cfg.blockXray && DomainRules.dedicatedXrayHost(d)) return true;
        if ((cfg.blockAds || cfg.blockTrackers) && "use-application-dns.net".equals(d)) return true;
        return kind.enabled(cfg.blockAds,cfg.blockTrackers,cfg.blockSocial,cfg.blockOem);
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
