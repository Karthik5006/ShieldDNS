package app.shielddns;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/** Checks a DNS response against the request before the VPN can forward or cache it. */
final class DnsAnswer {
    private static final int MAX_ALIASES = 16;
    private Map<String,String> aliases;
    private boolean zero, nonzero;

    boolean hasAliases() { return aliases != null; }
    boolean sinkhole() { return zero && !nonzero; }

    String blockedAlias(String original, Predicate<String> blocked) {
        if (aliases == null) return null;
        String host = original;
        for (int i = 0; i < aliases.size(); i++) {
            host = aliases.get(host);
            if (host == null) break;
            if (blocked.test(host)) return host;
        }
        return null;
    }

    private static int word(byte[] msg, int p) {
        return (msg[p] & 255) << 8 | (msg[p+1] & 255);
    }

    // A client query has exactly one uncompressed question. Reject partial labels,
    // ambiguous embedded dots, and non-standard operations instead of filtering prefixes.
    static int questionEnd(byte[] msg) {
        if (msg == null || msg.length < 17 || word(msg,4) != 1 || (msg[2]&0x78)!=0) return -1;
        int p = 12;
        while (p < msg.length && p < 267) {
            int len = msg[p++] & 255;
            if (len == 0) return p+4 <= msg.length ? p+4 : -1;
            if (len > 63 || p+len >= msg.length) return -1;
            for (int i = 0; i < len; i++) {
                int c = msg[p++] & 255;
                if (c < 33 || c > 126 || c == '.') return -1;
            }
        }
        return -1;
    }

    private static final class Reader {
        final byte[] data;
        int pos;
        Reader(byte[] data, int start) { this.data=data; pos=start; }

        // A compression pointer terminates the name at its original location.
        // Bound both jumps and expanded name size even on malformed answers.
        String name() {
            int p=pos, resume=-1, jumps=0;
            StringBuilder out=new StringBuilder();
            while (p < data.length) {
                int n=data[p++] & 255;
                if (n == 0) {
                    pos=resume < 0 ? p : resume;
                    return out.toString().toLowerCase(Locale.ROOT);
                }
                if ((n & 192)==192) {
                    if (p>=data.length || ++jumps>32) return null;
                    int next=((n & 63)<<8) | (data[p++] & 255);
                    if (next<12 || next>=p-2) return null;
                    if (resume<0) resume=p;
                    p=next;
                    continue;
                }
                if (n>63 || p+n>=data.length) return null;
                if (out.length()>0) out.append('.');
                if (out.length()+n>253) return null;
                while (n-->0) {
                    int c=data[p++]&255;
                    if (c<33 || c>126 || c=='.') return null;
                    out.append((char)c);
                }
            }
            return null;
        }
    }

    static DnsAnswer inspect(byte[] query, byte[] response) {
        int end=questionEnd(query);
        if (end<0 || response==null || questionEnd(response)!=end
                || (response[2]&0x80)==0 || word(response,0)!=word(query,0)) return null;
        for (int i=12;i<end;i++) {
            if (query[i]==response[i]) continue;
            if (i>=end-4 || Character.toLowerCase((char)query[i]) != Character.toLowerCase((char)response[i]))
                return null;
        }
        DnsAnswer answer=new DnsAnswer();
        Reader cursor=new Reader(response,end);
        int count=word(response,6);
        for (int i=0;i<count;i++) {
            String owner=cursor.name();
            int h=cursor.pos;
            if (owner==null || h+10>response.length) return null;
            int type=word(response,h), len=word(response,h+8);
            int start=h+10, next=start+len;
            if (next>response.length) return null;
            cursor.pos=next;
            if (word(response,h+2)!=1) continue;
            if (type==5) {
                cursor.pos=start;
                String target=cursor.name();
                if (target==null || target.isEmpty() || cursor.pos!=next) return null;
                if (answer.aliases==null) answer.aliases=new HashMap<>();
                if (answer.aliases.size()>=MAX_ALIASES) return null;
                answer.aliases.put(owner,target);
            } else if (type==1 || type==28) {
                if (len!=(type==1 ? 4 : 16)) return null;
                int bits=0;
                for (int j=start;j<next;j++) bits|=response[j];
                if (bits==0) answer.zero=true;
                else answer.nonzero=true;
            }
        }
        return answer;
    }
}
