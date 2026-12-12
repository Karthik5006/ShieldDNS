package app.shielddns;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** A complete, immutable pair. The offline build and the updater use the same importer. */
final class FilterData {
    static final FilterData EMPTY = new FilterData(Collections.emptySet(),Collections.emptySet(),0,0);
    final Set<String> ads, trackers;
    final long adVersion, privacyVersion;
    static final String BASE="https://easylist.to/easylist/";
    static final int MAX_BYTES=8*1024*1024;
    private static final Pattern HOST=Pattern.compile("[a-z0-9.-]+");
    private static final int MAGIC=0x53444e31;

    private FilterData(Set<String> ads,Set<String> trackers,long av,long pv) {
        this.ads=new PackedDomains(ads);
        this.trackers=new PackedDomains(trackers);
        adVersion=av;
        privacyVersion=pv;
    }
    int size() { return ads.size()+trackers.size(); }

    private static boolean valid(String host) {
        if (host.length()>253 || !HOST.matcher(host).matches()) return false;
        int start=0;
        for (int i=0; i<=host.length(); ++i) {
            if (i<host.length() && host.charAt(i)!='.') continue;
            if (i==start || i-start>63 || host.charAt(start)=='-' || host.charAt(i-1)=='-') return false;
            if (i==host.length()) return start>0 && i-start>=2 && Character.isLetter(host.charAt(start));
            start=i+1;
        }
        return false;
    }

    static final class Source {
        final Set<String> names=new HashSet<>(), except=new HashSet<>();
        long version;
        Source(DataInputStream in) throws IOException {
            version=in.readLong();
            for(Set<String> target:Arrays.asList(names,except)) {
                int count=in.readInt();
                if (count<0 || count>250000) throw new IOException("Invalid source length");
                for (int i=0;i<count;i++) target.add(in.readUTF());
            }
        }

        void write(DataOutputStream out) throws IOException {
            out.writeLong(version);
            for (Set<String> set:Arrays.asList(names,except)) {
                out.writeInt(set.size());
                for (String name:set) out.writeUTF(name);
            }
        }

        Source(byte[] input,String title) throws IOException {
            if (input.length==0 || input.length>MAX_BYTES || input[input.length-1]!='\n')
                throw new IOException("Incomplete feed");
            BufferedReader reader=new BufferedReader(new InputStreamReader(
                    new ByteArrayInputStream(input),StandardCharsets.UTF_8));
            String line=reader.readLine();
            if (line==null || !line.startsWith("[Adblock Plus ")) throw new IOException("Wrong format");
            boolean named=false;
            while ((line=reader.readLine())!=null) {
                if (line.equals("! Title: "+title)) named=true;
                if (line.startsWith("! Version: ") && line.matches("! Version: [0-9]{12}")) version=Long.parseLong(line.substring(11));
                // Only unconditional domain anchors. Never turn page, path or third-party rules into DNS rules.
                if (line.startsWith("||") && line.endsWith("^") && line.length()>3 && line.length()<=256) {
                    String d=line.substring(2,line.length()-1).toLowerCase(Locale.ROOT);
                    if (valid(d) && !DomainCatalog.protectedName(d)) names.add(d);
                } else if (line.startsWith("@@||") || line.startsWith("@@|https://") || line.startsWith("@@|http://")) {
                    String key=line.substring(line.startsWith("@@||") ? 4 : line.indexOf("://")+3)
                            .split("[/$^:?*]",2)[0].toLowerCase(Locale.ROOT);
                    if (valid(key)) except.add(key);
                }
            }
            if (!named || version==0) throw new IOException("Unexpected subscription");
        }
    }

    static FilterData merge(Source a, Source t) {
        Set<String> except=new HashSet<>(a.except);
        except.addAll(t.except);
        Set<String> parents=new HashSet<>();
        for (String d:except) {
            while (d.contains(".")) {
                parents.add(d);
                d=d.substring(d.indexOf('.')+1);
            }
        }
        Set<String> ads=new HashSet<>(a.names), tracking=new HashSet<>(t.names);
        for (Set<String> names:Arrays.asList(ads,tracking)) {
            names.removeAll(parents);
            names.removeIf(d -> DomainCatalog.hasSuffix(d,except));
        }
        tracking.removeAll(ads);
        return new FilterData(ads,tracking,a.version,t.version);
    }

    void validate(FilterData previous) throws IOException {
        if (ads.size()<10000 || trackers.size()<10000 || size()>250000
                || ads.size()<previous.ads.size()*0.7 || trackers.size()<previous.trackers.size()*0.7
                || adVersion<previous.adVersion || privacyVersion<previous.privacyVersion)
            throw new IOException("Older or incomplete lists");
    }

    void write(OutputStream stream) throws IOException {
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(stream));
        out.writeInt(MAGIC);
        out.writeLong(adVersion);
        out.writeLong(privacyVersion);
        for (Set<String> names:Arrays.asList(ads,trackers)) {
            out.writeInt(names.size());
            for (String name:new TreeSet<>(names)) out.writeUTF(name);
        }
        out.writeInt(MAGIC);
        out.flush();
    }

    private static Set<String> readNames(DataInputStream in) throws IOException {
        int n=in.readInt();
        if (n<10000 || n>250000) throw new IOException("Invalid count");
        Set<String> names=new HashSet<>(n*4/3+1);
        for (int i=0;i<n;i++) names.add(in.readUTF());
        return names;
    }

    static FilterData read(InputStream stream) throws IOException {
        DataInputStream in=new DataInputStream(new BufferedInputStream(stream));
        if (in.readInt()!=MAGIC) throw new IOException("Bad header");
        long av=in.readLong(), pv=in.readLong();
        FilterData result=new FilterData(readNames(in),readNames(in),av,pv);
        if (in.readInt()!=MAGIC || in.read()!=-1) throw new IOException("Bad footer");
        result.validate(EMPTY);
        return result;
    }
}
