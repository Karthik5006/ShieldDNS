package app.shielddns;

import java.net.IDN;
import java.net.URI;
import java.util.Locale;

final class InputChecks {
    static boolean ipv4(String ip) {
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        }
        return true;
    }

    static boolean https(String raw) {
        try {
            URI url = URI.create(raw);
            return "https".equals(url.getScheme()) && url.getHost() != null
                    && url.getRawUserInfo() == null && url.getRawFragment() == null
                    && url.getPort() != 0 && url.getPort() <= 65535;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static String domain(String input) {
        String name = input.trim().toLowerCase(Locale.ROOT);
        if (name.startsWith("https://") || name.startsWith("http://")) {
            name = name.substring(name.indexOf("//")+2);
        }
        name = name.split("[/?#]",2)[0];
        if (name.endsWith(".")) name = name.substring(0,name.length()-1);
        try {
            name = IDN.toASCII(name, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ignored) {
            return "";
        }
        if (name.length()>253 || name.indexOf('.')<1 || name.endsWith(".") || name.matches("[0-9.]+")) return "";
        return name;
    }
}
