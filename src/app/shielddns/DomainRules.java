package app.shielddns;

import java.util.Set;

final class DomainRules {
    // true = block, false = allow, null = fall through to category lists.
    static Boolean lookup(String d, Set<String> userAllowed, Set<String> userBlocked) {
        for (String key = d; ; key = key.substring(key.indexOf('.')+1)) {
            if (userAllowed.contains(key)) return false;
            if (userBlocked.contains(key)) return true;
            if (key.indexOf('.') < 0) break;
        }
        return null;
    }
}
