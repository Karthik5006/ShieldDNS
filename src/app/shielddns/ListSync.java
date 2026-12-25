package app.shielddns;

import java.io.*;
import java.net.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

/** Cache EasyList, EasyPrivacy, and AdGuard DNS filter together with HTTP validators. */
final class ListSync {
    final Feed ads, trackers, mobile;
    private static final int MAGIC = 0x53444c33;

    ListSync(Feed ads, Feed trackers) { this(ads, trackers, null); }
    ListSync(Feed ads, Feed trackers, Feed mobile) {
        this.ads = ads;
        this.trackers = trackers;
        this.mobile = mobile;
    }

    FilterData build() {
        return FilterData.merge(ads.rules, trackers.rules, mobile == null ? null : mobile.rules);
    }

    static final class Feed {
        final String etag, modified;
        final FilterData.Source rules;
        Feed(String tag, String date, FilterData.Source source) {
            etag = tag == null ? "" : tag;
            modified = date == null ? "" : date;
            rules = source;
        }
        Feed(DataInputStream in) throws IOException {
            this(in.readUTF(), in.readUTF(), new FilterData.Source(in));
        }
        void write(DataOutputStream out) throws IOException {
            out.writeUTF(etag);
            out.writeUTF(modified);
            rules.write(out);
        }
    }

    void write(OutputStream stream) throws IOException {
        GZIPOutputStream zip = new GZIPOutputStream(stream, 32768);
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(zip));
        out.writeInt(MAGIC);
        ads.write(out);
        trackers.write(out);
        out.writeBoolean(mobile != null);
        if (mobile != null) mobile.write(out);
        out.flush();
        zip.finish();
    }

    static ListSync read(InputStream stream) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))) {
            if (in.readInt() != MAGIC) throw new IOException("Invalid list cache");
            Feed a = new Feed(in);
            Feed t = new Feed(in);
            Feed m = in.readBoolean() ? new Feed(in) : null;
            if (in.read() != -1) throw new IOException("Unexpected trailing data");
            return new ListSync(a, t, m);
        }
    }

    static Feed fetch(HttpURLConnection conn, String title, Feed old, AtomicBoolean cancelled) throws IOException {
        try {
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            if (old != null) {
                if (!old.etag.isEmpty()) conn.setRequestProperty("If-None-Match", old.etag);
                if (!old.modified.isEmpty()) conn.setRequestProperty("If-Modified-Since", old.modified);
            }
            int status = conn.getResponseCode();
            if (status == 304 && old != null) return old;
            if (status != 200) throw new IOException("List download failed: " + status);
            long size = conn.getContentLengthLong();
            if (size > FilterData.MAX_BYTES) throw new IOException("Too large");
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (cancelled.get() || bytes.size() + n > FilterData.MAX_BYTES)
                        throw new IOException("Cancelled or too large");
                    bytes.write(buf, 0, n);
                }
                if (size >= 0 && size != bytes.size()) throw new IOException("Incomplete feed");
                return new Feed(conn.getHeaderField("ETag"), conn.getHeaderField("Last-Modified"),
                        new FilterData.Source(bytes.toByteArray(), title));
            }
        } finally {
            conn.disconnect();
        }
    }
}
