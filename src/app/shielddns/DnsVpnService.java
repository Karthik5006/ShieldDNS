package app.shielddns;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.system.OsConstants;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.ssl.HttpsURLConnection;

public final class DnsVpnService extends VpnService {

    public static final String ACTION_START = "app.shielddns.START";
    public static final String ACTION_STOP = "app.shielddns.STOP";
    public static final String ACTION_RESTART = "app.shielddns.RESTART";

    private static final String CHANNEL_ID = "shielddns_vpn_channel";
    private static final int NOTIF_ID = 2001;

    public static final int RESULT_ALLOWED = 0;
    public static final int RESULT_BLOCKED = 1;
    public static final int RESULT_CACHED = 2;

    public static final class QueryLogEntry {
        public final String time;
        public final String domain;
        public final String groupName;
        public final DomainClassifier.Category category;
        public final int resultType;
        public final long latencyMs;
        public int count;

        public QueryLogEntry(String time, String domain, String groupName,
                             DomainClassifier.Category category, int resultType, long latencyMs, int count) {
            this.time = time;
            this.domain = domain;
            this.groupName = groupName;
            this.category = category;
            this.resultType = resultType;
            this.latencyMs = latencyMs;
            this.count = count;
        }
    }

    public static final class DomainStat {
        public final String domain;
        public final DomainClassifier.Category category;
        public int hits;
        public int lastResultType;
        public String lastTime;

        public DomainStat(String domain, DomainClassifier.Category category, int lastResultType, String lastTime) {
            this.domain = domain;
            this.category = category;
            this.hits = 1;
            this.lastResultType = lastResultType;
            this.lastTime = lastTime;
        }
    }

    public static final class GroupSummary {
        public final String groupName;
        public int filteredCount;
        public int allowedCount;
        public int cachedCount;
        public long lastSeenMs;
        public final Map<String, DomainStat> domains = new HashMap<>();

        public GroupSummary(String groupName) {
            this.groupName = groupName;
        }

        public List<DomainStat> sortedDomains() {
            List<DomainStat> list = new ArrayList<>(domains.values());
            Collections.sort(list, (a, b) -> Integer.compare(b.hits, a.hits));
            return list;
        }
    }

    public interface UiListener {
        void onVpnStateChanged(boolean running);
        void onStatsUpdated(long blocked, long allowed, long cacheHits);
        void onLogUpdated(List<QueryLogEntry> timeline, List<GroupSummary> groups);
    }

    private static volatile DnsVpnService instance;
    private static final CopyOnWriteArrayList<UiListener> uiListeners = new CopyOnWriteArrayList<>();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final AtomicLong blockedCount = new AtomicLong(0);
    private static final AtomicLong allowedCount = new AtomicLong(0);
    private static final AtomicLong cacheHitCount = new AtomicLong(0);

    private static final Deque<QueryLogEntry> recentLogs = new ArrayDeque<>(150);
    private static final Map<String, GroupSummary> groupMap = new HashMap<>();
    private static final Object logLock = new Object();

    private final DnsCache dnsCache = new DnsCache();
    private BlocklistManager blocklist;
    private DomainGrouper grouper;
    private ConnectivityManager connectivityManager;
    private ParcelFileDescriptor tunInterface;
    private Thread tunReaderThread;
    private ThreadPoolExecutor queryPool;
    private final Object tunWriteLock = new Object();
    private FileOutputStream tunOut;

    private volatile boolean running = false;
    private volatile SettingsStore.Config activeConfig = new SettingsStore.Config();
    private long lastNotifUpdateMs = 0L;

    public static DnsVpnService getInstance() { return instance; }

    public static boolean isRunning() {
        DnsVpnService s = instance;
        return s != null && s.running;
    }

    public static void addUiListener(UiListener l) {
        if (l != null && !uiListeners.contains(l)) {
            uiListeners.add(l);
            l.onVpnStateChanged(isRunning());
            l.onStatsUpdated(blockedCount.get(), allowedCount.get(), cacheHitCount.get());
            l.onLogUpdated(getTimelineSnapshot(), getGroupsSnapshot());
        }
    }

    public static void removeUiListener(UiListener l) {
        uiListeners.remove(l);
    }

    public static List<QueryLogEntry> getTimelineSnapshot() {
        synchronized (logLock) {
            return new ArrayList<>(recentLogs);
        }
    }

    public static List<GroupSummary> getGroupsSnapshot() {
        synchronized (logLock) {
            List<GroupSummary> list = new ArrayList<>(groupMap.values());
            Collections.sort(list, Comparator.comparingLong((GroupSummary g) -> g.lastSeenMs).reversed());
            return list;
        }
    }

    public static void clearLogsAndStats() {
        blockedCount.set(0);
        allowedCount.set(0);
        cacheHitCount.set(0);
        synchronized (logLock) {
            recentLogs.clear();
            groupMap.clear();
        }
        DnsVpnService s = instance;
        if (s != null) s.dnsCache.clear();
        mainHandler.post(() -> {
            for (UiListener l : uiListeners) {
                l.onStatsUpdated(0, 0, 0);
                l.onLogUpdated(Collections.emptyList(), Collections.emptyList());
            }
        });
    }

    public static void applyConfig(Context ctx, SettingsStore.Config cfg) {
        SettingsStore.save(ctx, cfg);
        DnsVpnService s = instance;
        if (s != null) s.updateRuntimeConfig(cfg);
    }

    public static void reloadBlocklists() {
        DnsVpnService s = instance;
        if (s != null) {
            if (s.blocklist != null) s.blocklist.reloadRemoteLists();
            s.dnsCache.clear();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        System.setProperty("http.keepAlive", "true");
        System.setProperty("http.maxConnections", "4");

        connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        blocklist = new BlocklistManager(this);
        grouper = new DomainGrouper(this);
        updateRuntimeConfig(SettingsStore.load(this));
        createNotificationChannel();
    }

    public BlocklistManager getBlocklistManager() { return blocklist; }

    private void updateRuntimeConfig(SettingsStore.Config cfg) {
        boolean presetChanged = activeConfig == null || !activeConfig.presetId.equals(cfg.presetId);
        this.activeConfig = cfg;
        if (blocklist != null) blocklist.setCategories(cfg.blockAds, cfg.blockTrackers, cfg.blockSocial, cfg.blockOem);
        if (presetChanged || !cfg.cacheEnabled) dnsCache.clear();
        if (running) updateNotification(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopVpn();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_RESTART.equals(intent.getAction())) {
            stopVpn();
            startVpn();
            return START_STICKY;
        }
        startVpn();
        return START_STICKY;
    }

    @Override public void onRevoke() { stopVpn(); super.onRevoke(); }
    @Override public void onDestroy() { stopVpn(); instance = null; super.onDestroy(); }

    private synchronized void startVpn() {
        if (running) return;
        try {
            SettingsStore.Config cfg = SettingsStore.load(this);
            updateRuntimeConfig(cfg);

            Builder builder = new Builder()
                    .setSession("ShieldDNS")
                    .setMtu(1500)
                    .addAddress("10.215.173.1", 32)
                    .addDnsServer("10.215.173.2")
                    .addRoute("10.215.173.2", 32)
                    .setBlocking(true);

            try { builder.addDisallowedApplication(getPackageName()); } catch (Exception ignored) {}
            for (String pkg : cfg.bypassedApps) {
                try { builder.addDisallowedApplication(pkg); } catch (Exception ignored) {}
            }

            tunInterface = builder.establish();
            if (tunInterface == null) {
                notifyVpnState(false);
                return;
            }

            running = true;
            queryPool = new ThreadPoolExecutor(
                    0, 8, 15L, TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(64),
                    new ThreadPoolExecutor.DiscardOldestPolicy());
            queryPool.allowCoreThreadTimeOut(true);

            tunOut = new FileOutputStream(tunInterface.getFileDescriptor());
            startForeground(NOTIF_ID, buildNotification());
            notifyVpnState(true);

            tunReaderThread = new Thread(this::runTunReadLoop, "ShieldDNS-TUN");
            tunReaderThread.start();
        } catch (Exception e) {
            stopVpn();
        }
    }

    private synchronized void stopVpn() {
        running = false;
        if (queryPool != null) { queryPool.shutdownNow(); queryPool = null; }
        if (tunInterface != null) {
            try { tunInterface.close(); } catch (Exception ignored) {}
            tunInterface = null;
        }
        tunOut = null;
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Exception ignored) {}
        notifyVpnState(false);
    }

    private void runTunReadLoop() {
        ParcelFileDescriptor pfd = tunInterface;
        if (pfd == null) return;
        FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
        byte[] buffer = new byte[4096];

        while (running) {
            try {
                int len = in.read(buffer);
                if (len <= 0) continue;

                DnsPacketCodec.ParsedDnsPacket req = DnsPacketCodec.parseIpv4UdpDns(buffer, len);
                if (req == null) continue;

                int ownerUid = lookupConnectionUid(req);
                String domain = req.queryDomain;
                String group = grouper.resolveGroup(ownerUid, domain);

                if (!domain.isEmpty() && blocklist != null && blocklist.isBlocked(domain)) {
                    byte[] blockedDns = DnsPacketCodec.buildBlockedDnsResponse(req.dnsPayload);
                    writeResponseToTun(req, blockedDns);
                    blockedCount.incrementAndGet();
                    recordLog(domain, group, RESULT_BLOCKED, 0L);
                    continue;
                }

                if (activeConfig.cacheEnabled && !domain.isEmpty() && req.dnsPayload.length >= 16) {
                    String key = DnsCache.makeCacheKey(domain, req.dnsPayload);
                    byte[] cached = dnsCache.get(key, req.dnsPayload[0], req.dnsPayload[1]);
                    if (cached != null) {
                        writeResponseToTun(req, cached);
                        cacheHitCount.incrementAndGet();
                        allowedCount.incrementAndGet();
                        recordLog(domain, group, RESULT_CACHED, 0L);
                        continue;
                    }
                }

                ThreadPoolExecutor pool = queryPool;
                if (pool != null && !pool.isShutdown()) {
                    pool.execute(() -> handleUpstreamRequest(req, group));
                }
            } catch (Exception e) {
                if (!running) break;
            }
        }
    }

    private int lookupConnectionUid(DnsPacketCodec.ParsedDnsPacket req) {
        if (Build.VERSION.SDK_INT < 29 || connectivityManager == null) return -1;
        try {
            InetSocketAddress local = new InetSocketAddress(InetAddress.getByAddress(req.srcIp), req.srcPort);
            InetSocketAddress remote = new InetSocketAddress(InetAddress.getByAddress(req.dstIp), req.dstPort);
            return connectivityManager.getConnectionOwnerUid(OsConstants.IPPROTO_UDP, local, remote);
        } catch (Exception ignored) {
            return -1;
        }
    }

    private void handleUpstreamRequest(DnsPacketCodec.ParsedDnsPacket req, String group) {
        long startNs = System.nanoTime();
        String domain = req.queryDomain;

        byte[] upstreamResp = resolveUpstream(req.dnsPayload);
        if (upstreamResp != null && upstreamResp.length >= 12) {
            writeResponseToTun(req, upstreamResp);
            long ms = Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
            boolean upstreamBlocked = isZeroIpOrNxdomain(upstreamResp);
            if (upstreamBlocked) {
                blockedCount.incrementAndGet();
            } else {
                allowedCount.incrementAndGet();
                if (activeConfig.cacheEnabled && !domain.isEmpty()) {
                    dnsCache.put(DnsCache.makeCacheKey(domain, req.dnsPayload), upstreamResp);
                }
            }
            recordLog(domain.isEmpty() ? "(query)" : domain, group,
                    upstreamBlocked ? RESULT_BLOCKED : RESULT_ALLOWED, ms);
        }
    }

    private byte[] resolveUpstream(byte[] dnsQuery) {
        SettingsStore.Config cfg = activeConfig;
        String dohUrl = "custom".equals(cfg.presetId)
                ? cfg.customDoh : DnsPreset.findById(cfg.presetId).dohUrl;
        if (cfg.useDoh && dohUrl != null && dohUrl.startsWith("https://")) {
            byte[] resp = queryDoH(dohUrl, dnsQuery);
            if (resp != null) return resp;
        }
        String primaryIp = ("custom".equals(cfg.presetId) && !cfg.customIp.isEmpty())
                ? cfg.customIp : DnsPreset.findById(cfg.presetId).primaryIp;
        byte[] resp = queryUdp(primaryIp, dnsQuery);
        if (resp != null) return resp;

        String secondaryIp = "custom".equals(cfg.presetId)
                ? "1.1.1.1" : DnsPreset.findById(cfg.presetId).secondaryIp;
        if (secondaryIp != null && !secondaryIp.isEmpty() && !secondaryIp.equals(primaryIp)) {
            return queryUdp(secondaryIp, dnsQuery);
        }
        return null;
    }

    private byte[] queryDoH(String dohUrl, byte[] dnsQuery) {
        HttpsURLConnection conn = null;
        try {
            conn = (HttpsURLConnection) new URL(dohUrl).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/dns-message");
            conn.setRequestProperty("Accept", "application/dns-message");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(dnsQuery);
                os.flush();
            }
            if (conn.getResponseCode() == 200) {
                try (InputStream is = conn.getInputStream();
                     ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[1024];
                    int r;
                    while ((r = is.read(buf)) != -1) baos.write(buf, 0, r);
                    return baos.toByteArray();
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private byte[] queryUdp(String serverIp, byte[] dnsQuery) {
        if (serverIp == null || serverIp.isEmpty()) return null;
        try (DatagramSocket socket = new DatagramSocket()) {
            protect(socket);
            socket.setSoTimeout(2500);
            socket.send(new DatagramPacket(dnsQuery, dnsQuery.length, InetAddress.getByName(serverIp), 53));

            byte[] respBuf = new byte[2048];
            DatagramPacket inPkt = new DatagramPacket(respBuf, respBuf.length);
            socket.receive(inPkt);

            byte[] out = new byte[inPkt.getLength()];
            System.arraycopy(respBuf, 0, out, 0, inPkt.getLength());
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void writeResponseToTun(DnsPacketCodec.ParsedDnsPacket req, byte[] dnsResp) {
        byte[] ipPacket = DnsPacketCodec.buildIpv4UdpResponse(req, dnsResp);
        synchronized (tunWriteLock) {
            if (tunOut != null && running) {
                try { tunOut.write(ipPacket); } catch (Exception ignored) {}
            }
        }
    }

    private static boolean isZeroIpOrNxdomain(byte[] dns) {
        if (dns == null || dns.length < 12) return false;
        if ((dns[3] & 0x0F) == 3) return true;
        int ancount = ((dns[6] & 0xFF) << 8) | (dns[7] & 0xFF);
        if (ancount == 1 && dns.length >= 16) {
            int n = dns.length;
            if (dns[n - 4] == 0 && dns[n - 3] == 0 && dns[n - 2] == 0 && dns[n - 1] == 0
                    && dns[n - 5] == 4 && dns[n - 6] == 0) {
                return true;
            }
        }
        return false;
    }

    private void recordLog(String domain, String groupName, int resultType, long latencyMs) {
        long nowMs = System.currentTimeMillis();
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(nowMs));
        DomainClassifier.Category cat = blocklist != null
                ? blocklist.classify(domain) : DomainClassifier.Category.UNKNOWN;

        synchronized (logLock) {
            QueryLogEntry head = recentLogs.peekFirst();
            if (head != null && head.domain.equals(domain) && head.resultType == resultType) {
                head.count++;
            } else {
                recentLogs.addFirst(new QueryLogEntry(ts, domain, groupName, cat, resultType, latencyMs, 1));
                while (recentLogs.size() > 150) recentLogs.removeLast();
            }

            GroupSummary gs = groupMap.get(groupName);
            if (gs == null) {
                gs = new GroupSummary(groupName);
                groupMap.put(groupName, gs);
            }
            gs.lastSeenMs = nowMs;
            if (resultType == RESULT_BLOCKED) gs.filteredCount++;
            else if (resultType == RESULT_CACHED) gs.cachedCount++;
            else gs.allowedCount++;

            DomainStat ds = gs.domains.get(domain);
            if (ds == null) {
                gs.domains.put(domain, new DomainStat(domain, cat, resultType, ts));
            } else {
                ds.hits++;
                ds.lastResultType = resultType;
                ds.lastTime = ts;
            }
        }

        updateNotification(false);
        if (uiListeners.isEmpty()) return;

        List<QueryLogEntry> timelineSnap = getTimelineSnapshot();
        List<GroupSummary> groupSnap = getGroupsSnapshot();
        long b = blockedCount.get();
        long a = allowedCount.get();
        long c = cacheHitCount.get();
        mainHandler.post(() -> {
            for (UiListener l : uiListeners) {
                l.onStatsUpdated(b, a, c);
                l.onLogUpdated(timelineSnap, groupSnap);
            }
        });
    }

    private void notifyVpnState(boolean isRunning) {
        mainHandler.post(() -> {
            for (UiListener l : uiListeners) l.onVpnStateChanged(isRunning);
        });
    }

    private void createNotificationChannel() {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "ShieldDNS", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("DNS protection status");
        ch.setShowBadge(false);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.createNotificationChannel(ch);
    }

    private void updateNotification(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotifUpdateMs < 30_000L) return;
        lastNotifUpdateMs = now;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification());
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent stop = new Intent(this, DnsVpnService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        String name = "custom".equals(activeConfig.presetId)
                ? "Custom DNS" : DnsPreset.findById(activeConfig.presetId).name;

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("ShieldDNS • " + name)
                .setContentText("Blocked: " + blockedCount.get() + " • Cached: " + cacheHitCount.get())
                .setContentIntent(contentPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", stopPi).build())
                .build();
    }
}
