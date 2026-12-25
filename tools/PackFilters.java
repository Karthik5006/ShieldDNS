package app.shielddns;

import java.io.*;
import java.nio.file.*;
import java.util.Locale;

/** Build the offline snapshot from EasyList, EasyPrivacy, and optional AdGuard DNS filter. */
public class PackFilters {
    static void addPlain(FilterData.Source source, Path path) throws IOException {
        try (BufferedReader in = Files.newBufferedReader(path)) {
            String line;
            while ((line = in.readLine()) != null) {
                String d = line.split("#", 2)[0].trim().toLowerCase(Locale.ROOT);
                if (d.isEmpty() || d.startsWith("!")) continue;
                if (d.endsWith(".")) d = d.substring(0, d.length() - 1);
                if (!d.matches("[a-z0-9.-]+") || !d.equals(InputChecks.domain(d)))
                    throw new IOException("Expected a single plain domain per line in " + path);
                if (!DomainCatalog.protectedName(d)) source.names.add(d);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 3 && args.length != 4 && args.length != 5)
            throw new IOException("Usage: PackFilters easylist easyprivacy [adguard_dns] output [ad-domains tracker-domains]");
        var ads = new FilterData.Source(Files.readAllBytes(Path.of(args[0])), "EasyList");
        var trackers = new FilterData.Source(Files.readAllBytes(Path.of(args[1])), "EasyPrivacy");
        FilterData.Source mobile = null;
        Path outputPath;
        if (args.length == 4) {
            mobile = new FilterData.Source(Files.readAllBytes(Path.of(args[2])), "AdGuard DNS filter");
            outputPath = Path.of(args[3]);
        } else {
            outputPath = Path.of(args[2]);
            if (args.length == 5) {
                addPlain(ads, Path.of(args[3]));
                addPlain(trackers, Path.of(args[4]));
            }
        }
        FilterData data = FilterData.merge(ads, trackers, mobile);
        data.validate(FilterData.EMPTY);
        try (var output = Files.newOutputStream(outputPath)) {
            data.write(output);
        }
        System.out.printf("%d ads, %d trackers, %d exact exceptions, versions %d / %d / %d%n",
                data.ads.size(), data.trackers.size(), data.allow.size(),
                data.adVersion, data.privacyVersion, data.mobileVersion);
    }
}
