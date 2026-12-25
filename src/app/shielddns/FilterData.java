package app.shielddns;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A complete, immutable filter bundle. The offline build and updater share this importer. */
final class FilterData {
    static final FilterData EMPTY = new FilterData(
            Collections.emptySet(), Collections.emptySet(), Collections.emptySet(), 0, 0, 0);
    final Set<String> ads, trackers, allow;
    final long adVersion, privacyVersion, mobileVersion;
    static final String BASE = "https://easylist.to/easylist/";
    static final String ADGUARD_URL = "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt";
    static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final Pattern HOST = Pattern.compile("[a-z0-9.-]+");
    private static final Pattern LAST_MODIFIED = Pattern.compile(
            "! Last modified:\\s*(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}).*");
    private static final int MAGIC = 0x53444e32;

    private FilterData(Set<String> ads, Set<String> trackers, Set<String> allow,
                       long av, long pv, long mv) {
        this.ads = ads instanceof PackedDomains ? ads : new PackedDomains(ads);
        this.trackers = trackers instanceof PackedDomains ? trackers : new PackedDomains(trackers);
        this.allow = allow instanceof PackedDomains ? allow : new PackedDomains(allow);
        adVersion = av;
        privacyVersion = pv;
        mobileVersion = mv;
    }

    int size() { return ads.size() + trackers.size(); }

    private static boolean valid(String host) {
        if (host.length() > 253 || !HOST.matcher(host).matches()) return false;
        int start = 0;
        for (int i = 0; i <= host.length(); ++i) {
            if (i < host.length() && host.charAt(i) != '.') continue;
            if (i == start || i - start > 63 || host.charAt(start) == '-' || host.charAt(i - 1) == '-') return false;
            if (i == host.length()) return start > 0 && i - start >= 2 && Character.isLetter(host.charAt(start));
            start = i + 1;
        }
        return false;
    }

    static final class Source {
        final Set<String> names = new HashSet<>(), except = new HashSet<>();
        long version;

        Source(DataInputStream in) throws IOException {
            version = in.readLong();
            for (Set<String> target : Arrays.asList(names, except)) {
                int count = in.readInt();
                if (count < 0 || count > 350000) throw new IOException("Invalid source length");
                for (int i = 0; i < count; i++) target.add(in.readUTF());
            }
        }

        void write(DataOutputStream out) throws IOException {
            out.writeLong(version);
            for (Set<String> set : Arrays.asList(names, except)) {
                out.writeInt(set.size());
                for (String name : set) out.writeUTF(name);
            }
        }

        Source(byte[] input, String title) throws IOException {
            if (input.length == 0 || input.length > MAX_BYTES)
                throw new IOException("Incomplete feed");
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new ByteArrayInputStream(input), StandardCharsets.UTF_8));
            String line = reader.readLine();
            if (line == null) throw new IOException("Empty feed");
            boolean abpHeader = line.startsWith("[Adblock Plus ");
            boolean adguardHeader = line.equals("!") || line.startsWith("! Title: ");
            if (!abpHeader && !adguardHeader) throw new IOException("Wrong format");
            if (abpHeader && input[input.length - 1] != '\n') throw new IOException("Incomplete feed");

            boolean named = line.equals("! Title: " + title);
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.equals("! Title: " + title)) named = true;
                if (version == 0 && line.startsWith("! Version: ") && line.matches("! Version: [0-9]{12}")) {
                    version = Long.parseLong(line.substring(11));
                } else if (version == 0 && line.startsWith("! Last modified:")) {
                    Matcher m = LAST_MODIFIED.matcher(line);
                    if (m.matches()) {
                        version = Long.parseLong(m.group(1) + m.group(2) + m.group(3) + m.group(4) + m.group(5));
                    }
                }
                // Only unconditional whole-domain rules. Never turn path, query, or $domain-scoped
                // entries into global DNS blocks or global DNS allow exceptions.
                if (line.startsWith("||") && line.endsWith("^") && line.length() > 3 && line.length() <= 256) {
                    String d = line.substring(2, line.length() - 1).toLowerCase(Locale.ROOT);
                    if (valid(d) && !DomainCatalog.protectedName(d)) names.add(d);
                } else if (line.startsWith("@@||") && (line.endsWith("^") || line.endsWith("^|"))
                        && line.length() > 5 && line.length() <= 258) {
                    int end = line.endsWith("^|") ? line.length() - 2 : line.length() - 1;
                    String key = line.substring(4, end).toLowerCase(Locale.ROOT);
                    if (valid(key)) except.add(key);
                }
            }
            if (!named || version == 0) throw new IOException("Unexpected subscription: " + title);
        }
    }

    static FilterData merge(Source a, Source t) {
        return merge(a, t, null);
    }

    static FilterData merge(Source a, Source t, Source mobile) {
        Set<String> allow = new HashSet<>(a.except);
        allow.addAll(t.except);
        if (mobile != null) allow.addAll(mobile.except);

        Set<String> tracking = new HashSet<>(t.names);
        Set<String> ads = new HashSet<>(a.names);
        if (mobile != null) {
            for (String d : mobile.names) {
                if (!tracking.contains(d)) ads.add(d);
            }
        }
        // Only remove exact matches from block sets so a narrow subdomain exception
        // (e.g. @@||5471782.fls.doubleclick.net^|) never wipes out doubleclick.net.
        ads.removeAll(allow);
        tracking.removeAll(allow);
        tracking.removeAll(ads);
        long mv = mobile != null ? mobile.version : 0L;
        return new FilterData(ads, tracking, allow, a.version, t.version, mv);
    }

    void validate(FilterData previous) throws IOException {
        if (ads.size() < 10000 || trackers.size() < 10000 || size() > 350000
                || ads.size() < previous.ads.size() * 0.7 || trackers.size() < previous.trackers.size() * 0.7
                || adVersion < previous.adVersion || privacyVersion < previous.privacyVersion
                || (previous.mobileVersion > 0 && mobileVersion < previous.mobileVersion))
            throw new IOException("Older or incomplete lists");
    }

    void write(OutputStream stream) throws IOException {
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(stream));
        out.writeInt(MAGIC);
        out.writeLong(adVersion);
        out.writeLong(privacyVersion);
        out.writeLong(mobileVersion);
        for (Set<String> names : Arrays.asList(ads, trackers, allow)) {
            out.writeInt(names.size());
            for (String name : new TreeSet<>(names)) out.writeUTF(name);
        }
        out.writeInt(MAGIC);
        out.flush();
    }

    static FilterData read(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(stream));
        if (in.readInt() != MAGIC) throw new IOException("Bad header");
        long av = in.readLong(), pv = in.readLong(), mv = in.readLong();
        FilterData result = new FilterData(
                new PackedDomains(in), new PackedDomains(in), new PackedDomains(in), av, pv, mv);
        if (in.readInt() != MAGIC || in.read() != -1) throw new IOException("Bad footer");
        result.validate(EMPTY);
        return result;
    }
}
