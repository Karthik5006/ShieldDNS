package app.shielddns;

import java.util.Set;

final class DomainRules {
    // Experimental. Only match a distinct X-Ray service label within these namespaces.
    // Shared playback and metadata APIs cannot be filtered by URL path at DNS level.
    static boolean dedicatedXrayHost(String host) {
        if (!(host.endsWith(".primevideo.com") || host.endsWith(".amazon.com")
                || host.endsWith(".amazon.in") || host.endsWith(".imdb.com"))) return false;
        int start = 0;
        while (start < host.length()) {
            int end = host.indexOf('.', start);
            if (end < 0) break;
            switch (host.substring(start, end)) {
                case "xray": case "x-ray": case "xray-api": case "xray-service":
                    return true;
            }
            start = end + 1;
        }
        return false;
    }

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
