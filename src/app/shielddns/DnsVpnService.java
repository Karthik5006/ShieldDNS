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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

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
        public final String alias;
        public final String time;
        public final DomainCatalog.Kind category;
        public final String domain;
        public final String groupName;
        public final int resultType;
        public final long latencyMs;
        public final int count;

        public QueryLogEntry(String time, String domain, String groupName, int resultType, long latencyMs, int count, DomainCatalog.Kind category, String alias) {
            this.alias=alias;
            this.category=category;
            this.time = time;
            this.domain = domain;
            this.groupName = groupName;
            this.resultType = resultType;
            this.latencyMs = latencyMs;
            this.count = count;
        }
    }

    public static final class DomainStat {
        public final DomainCatalog.Kind category;
        public final String domain;
        public int hits;
        public int lastResultType;
        public String lastTime;

        public DomainStat(String domain, int lastResultType, String lastTime, DomainCatalog.Kind category) {
            this.category=category;
            this.domain = domain;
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
        public final Map<String, DomainStat> domains = new java.util.LinkedHashMap<>(16,0.75f,true);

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
        boolean wantsActivity();
        void onLogUpdated(List<QueryLogEntry> timeline, List<GroupSummary> groups);
    }

    private static volatile DnsVpnService instance;
    private static final CopyOnWriteArrayList<UiListener> uiListeners = new CopyOnWriteArrayList<>();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final AtomicLong blockedCount = new AtomicLong(0);
    private static final AtomicLong allowedCount = new AtomicLong(0);
    private static final AtomicLong cacheHitCount = new AtomicLong(0);

    private static final Deque<QueryLogEntry> recentLogs = new ArrayDeque<>(150);
    private static final Map<String, GroupSummary> groupMap = new java.util.LinkedHashMap<>(16,0.75f,true);
    private static final java.util.concurrent.atomic.AtomicBoolean pending = new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile boolean providerError;
    public static boolean hasProviderError() { return providerError; }
    private static final Object logLock = new Object();

    private final DnsCache dnsCache = new DnsCache();
    private BlocklistManager blocklist;
    private DomainGrouper grouper;
    private ConnectivityManager connectivityManager;
    private volatile ParcelFileDescriptor tunInterface;
    private Thread tunReaderThread;
    private volatile ThreadPoolExecutor queryPool;
    private final Object tunWriteLock = new Object();
    private volatile FileOutputStream tunOut;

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
            if (l.wantsActivity()) l.onLogUpdated(getTimelineSnapshot(), getGroupsSnapshot());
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
            List<GroupSummary> list = new ArrayList<>();
            for (GroupSummary src : groupMap.values()) {
                GroupSummary copy = new GroupSummary(src.groupName);
                copy.lastSeenMs = src.lastSeenMs;
                copy.allowedCount = src.allowedCount;
                copy.filteredCount = src.filteredCount;
                copy.cachedCount = src.cachedCount;
                copy.domains.putAll(src.domains);
                list.add(copy);
            }
            Collections.sort(list, Comparator.comparingLong((GroupSummary g) -> g.lastSeenMs).reversed());
            return list;
        }
    }

    public static void clearLogsAndStats() {
        synchronized (logLock) {
            blockedCount.set(0);
            allowedCount.set(0);
            cacheHitCount.set(0);
            recentLogs.clear();
            groupMap.clear();
        }
        DnsVpnService s = instance;
        if (s != null) {
            s.dnsCache.clear();
            s.updateNotification(true);
        }
        publish();
    }

    private static void publish() {
        pending.set(false);
        if (uiListeners.isEmpty()) return;
        List<QueryLogEntry> timeline = null;
        List<GroupSummary> groups = null;
        for (UiListener listener : uiListeners) {
            listener.onStatsUpdated(blockedCount.get(), allowedCount.get(), cacheHitCount.get());
            if (listener.wantsActivity()) {
                if (timeline == null) {
                    timeline = getTimelineSnapshot();
                    groups = getGroupsSnapshot();
                }
                listener.onLogUpdated(timeline,groups);
            }
        }
    }

    private static void scheduleRefresh() {
        if (!uiListeners.isEmpty() && pending.compareAndSet(false,true))
            mainHandler.postDelayed(DnsVpnService::publish,250);
    }

    public static void forgetActivity() {
        synchronized (logLock) {
            recentLogs.clear();
            groupMap.clear();
        }
        scheduleRefresh();
    }

    public static void applyConfig(Context ctx, SettingsStore.Config cfg) {
        SettingsStore.save(ctx, cfg);
        DnsVpnService s = instance;
        if (s != null) s.updateRuntimeConfig(SettingsStore.load(ctx));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        FilterUpdates.init(this);
        System.setProperty("http.keepAlive", "true");
        System.setProperty("http.maxConnections", "8");

        connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        blocklist = new BlocklistManager(this);
        grouper = new DomainGrouper(this);
        updateRuntimeConfig(SettingsStore.load(this));
        createNotificationChannel();
        instance = this;
    }

    public BlocklistManager getBlocklistManager() { return blocklist; }

    private synchronized void updateRuntimeConfig(SettingsStore.Config cfg) {
        activeConfig = cfg;
        providerError = false;

        dnsCache.clear();
        if (running) { updateNotification(true); scheduleRefresh(); }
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

            if (!SettingsStore.isDisclosureAccepted(this)) {
                startupFailed();
                return;
            }
            Builder builder = new Builder()
                    .setSession("ShieldDNS")
                    .setMtu(4096)
                    .addAddress("10.215.173.1", 32)
                    .addDnsServer("10.215.173.2")
                    .addRoute("10.215.173.2", 32)
                    .addAddress("fd00:1:fd00:1:fd00:1:fd00:1", 128)
                    .addDnsServer("fd00:1:fd00:1:fd00:1:fd00:2")
                    .addRoute("fd00:1:fd00:1:fd00:1:fd00:2", 128)
                    .setBlocking(true);
            if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false);

            builder.addDisallowedApplication(getPackageName());
            for (String pkg : cfg.bypassedApps) {
                try { builder.addDisallowedApplication(pkg); } catch (Exception ignored) {}
            }

            tunInterface = builder.establish();
            if (tunInterface == null) {
                startupFailed();
                return;
            }

            running = true;
            queryPool = new ThreadPoolExecutor(
                    6, 16, 20L, TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(128),
                    new ThreadPoolExecutor.AbortPolicy());
            queryPool.allowCoreThreadTimeOut(true);

            tunOut = new FileOutputStream(tunInterface.getFileDescriptor());
            startForeground(NOTIF_ID, buildNotification());
            notifyVpnState(true);

            ParcelFileDescriptor session = tunInterface;
            tunReaderThread = new Thread(() -> runTunReadLoop(session), "ShieldDNS-TUN");
            tunReaderThread.start();
        } catch (Exception e) {
            startupFailed();
        }
    }

    private void startupFailed() {
        stopVpn();
        stopSelf();
        android.widget.Toast.makeText(this,"Could not start DNS protection. Check Android VPN permissions.",
                android.widget.Toast.LENGTH_LONG).show();
    }

    private synchronized void stopVpn() {
        running = false;
        providerError = false;
        if (queryPool != null) { queryPool.shutdownNow(); queryPool = null; }
        if (tunInterface != null) {
            try { tunInterface.close(); } catch (Exception ignored) {}
            tunInterface = null;
        }
        tunOut = null;
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Exception ignored) {}
        notifyVpnState(false);
    }

    private void runTunReadLoop(ParcelFileDescriptor pfd) {
        try { FilterUpdates.waitForLocalCopy(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        if (pfd == null) return;
        FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
        byte[] buffer = new byte[4096];

        while (running && pfd == tunInterface) {
            try {
                int len = in.read(buffer);
                if (len < 0 || pfd != tunInterface) break;

                DnsPacketCodec.ParsedDnsPacket req = DnsPacketCodec.parseUdpDns(buffer, len);
                if (req == null) continue;

                String domain = req.queryDomain;
                SettingsStore.Config snapshot=activeConfig;
                String group = snapshot.showActivity ? grouper.resolveGroup(lookupConnectionUid(req), domain) : null;
                DomainCatalog.Kind category=DomainCatalog.classify(domain);
                if (blocklist.isBlocked(domain,category,snapshot)) {
                    byte[] blockedDns = DnsPacketCodec.buildBlockedDnsResponse(req.dnsPayload);
                    writeResponseToTun(pfd,req, blockedDns);

                    recordLog(domain, group, RESULT_BLOCKED, 0L,category);
                    continue;
                }

                if (snapshot.cacheEnabled && !domain.isEmpty() && req.dnsPayload.length >= 16) {
                    String key = DnsCache.makeCacheKey(domain, req.dnsPayload);
                    byte[] cached = dnsCache.get(key, req.dnsPayload[0], req.dnsPayload[1]);
                    if (cached != null) {
                        writeResponseToTun(pfd,req, cached);

                        recordLog(domain, group, RESULT_CACHED, 0L,category);
                        continue;
                    }
                }

                ThreadPoolExecutor pool = queryPool;
                if (pool != null && !pool.isShutdown()) {

                    try {
                        pool.execute(() -> handleUpstreamRequest(pfd,req,group,snapshot,category));
                    } catch (java.util.concurrent.RejectedExecutionException overloaded) {
                        sendFailure(pfd,req);
                    }
                }
            } catch (Exception e) {
                if (e instanceof java.io.IOException || !running) break;
            }
        }
        mainHandler.post(() -> {
            if (running && tunInterface == pfd) {
                stopVpn();
                stopSelf();
            }
        });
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

    private void sendFailure(ParcelFileDescriptor pfd, DnsPacketCodec.ParsedDnsPacket req) {
        byte[] failed = DnsPacketCodec.buildBlockedDnsResponse(req.dnsPayload);
        failed[3] = (byte)0x82; // SERVFAIL lets the client retry without caching a denial.
        writeResponseToTun(pfd,req,failed);
    }

    private void handleUpstreamRequest(ParcelFileDescriptor pfd, DnsPacketCodec.ParsedDnsPacket req, String group, SettingsStore.Config cfg, DomainCatalog.Kind category) {
        long startNs = System.nanoTime();
        String domain = req.queryDomain;

        if (tunInterface != pfd || !running) return;
        byte[] response = resolveUpstream(cfg,req.dnsPayload);
        DnsAnswer answer = DnsAnswer.inspect(req.dnsPayload,response);
        synchronized (this) {
            if (!running || tunInterface != pfd) return;
            if (cfg != activeConfig || answer == null || response.length>4048 || (response[3]&15)==2 || (response[3]&15)==5) {
                if (cfg == activeConfig) {
                    if (!providerError) {
                        providerError = true;
                        updateNotification(true);
                        scheduleRefresh();
                    }
                }
                sendFailure(pfd,req);
                return;
            }
            if (providerError) {
                providerError = false;
                updateNotification(true);
            }
            // Preserve an explicit allow on the requested name. Only follow aliases
            // connected to this question, never unrelated or additional records.
            String denied = null;
            if ((response[3]&15)==0 && answer.hasAliases() && !blocklist.explicitlyAllowed(domain)) {
                denied = answer.blockedAlias(domain,
                        target -> blocklist.isBlocked(target,DomainCatalog.classify(target),cfg));
            }
            if (denied != null) {
                writeResponseToTun(pfd,req,DnsPacketCodec.buildBlockedDnsResponse(req.dnsPayload));
                recordLog(domain, group, RESULT_BLOCKED,
                        Math.max(1L,(System.nanoTime()-startNs)/1_000_000L), DomainCatalog.Kind.ALIAS, denied);
                return;
            }
            writeResponseToTun(pfd,req,response);
            boolean blocked = answer.sinkhole();
            // An alias may become blocked after a list refresh or a rule change.
            if (!blocked && !answer.hasAliases() && cfg.cacheEnabled && !domain.isEmpty()) {
                dnsCache.put(DnsCache.makeCacheKey(domain, req.dnsPayload),response);
            }
            long ms = Math.max(1L, (System.nanoTime()-startNs)/1_000_000L);
            recordLog(domain.isEmpty() ? "(query)" : domain,group,blocked ? RESULT_BLOCKED : RESULT_ALLOWED,ms,category);
        }
    }

    private byte[] resolveUpstream(SettingsStore.Config cfg, byte[] query) {
        boolean custom = "custom".equals(cfg.presetId);
        DnsPreset preset = DnsPreset.findById(cfg.presetId);
        if (cfg.useDoh) {
            String url = custom ? cfg.customDoh : preset.dohUrl;
            return InputChecks.https(url) ? DnsTransport.queryDoH(url,query) : null;
        }
        if (custom) return queryUdp(cfg.customIp,query);
        byte[] response = queryUdp(preset.primaryIp,query);
        if (response != null || preset.primaryIp.equals(preset.secondaryIp)) return response;
        return queryUdp(preset.secondaryIp,query);
    }

    private byte[] queryUdp(String ip, byte[] query) {
        if (!InputChecks.ipv4(ip)) return null;
        return DnsTransport.queryUdp(new InetSocketAddress(ip,53),query,this::protect);
    }

    private void writeResponseToTun(ParcelFileDescriptor pfd, DnsPacketCodec.ParsedDnsPacket req, byte[] dnsResp) {
        byte[] ipPacket = DnsPacketCodec.buildUdpResponse(req, dnsResp);
        synchronized (tunWriteLock) {
            if (pfd == tunInterface && tunOut != null && running) {
                try { tunOut.write(ipPacket); } catch (Exception ignored) {}
            }
        }
    }

    private void recordLog(String domain, String groupName, int resultType, long latencyMs, DomainCatalog.Kind category) {
        recordLog(domain,groupName,resultType,latencyMs,category,null);
    }

    private void recordLog(String domain, String groupName, int resultType, long latencyMs,
                           DomainCatalog.Kind category, String alias) {
        synchronized (logLock) {
            if (resultType == RESULT_BLOCKED) blockedCount.incrementAndGet();
            else if (resultType == RESULT_CACHED) cacheHitCount.incrementAndGet();
            else allowedCount.incrementAndGet();
            if (activeConfig.showActivity && groupName != null)
                appendActivity(domain,groupName,resultType,latencyMs,category,alias);
        }
        updateNotification(false);
        scheduleRefresh();
    }

    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.US);

    // Called with logLock. Each entry is immutable once visible to the UI.
    private void appendActivity(String domain, String groupName, int resultType, long latencyMs,
                                DomainCatalog.Kind category, String alias) {
        long nowMs = System.currentTimeMillis();
        String ts = clock.format(new Date(nowMs));
        QueryLogEntry head = recentLogs.peekFirst();
        if (head != null && head.domain.equals(domain) && head.groupName.equals(groupName) && head.resultType == resultType && head.category==category && java.util.Objects.equals(alias,head.alias)) {
            recentLogs.removeFirst();
            recentLogs.addFirst(new QueryLogEntry(ts,domain,groupName,resultType,latencyMs,head.count+1,category,alias));
        } else {
            recentLogs.addFirst(new QueryLogEntry(ts, domain, groupName, resultType, latencyMs, 1,category,alias));
            while (recentLogs.size() > 150) recentLogs.removeLast();
        }

        GroupSummary gs = groupMap.get(groupName);
        if (gs == null) {
            gs = new GroupSummary(groupName);
            if (groupMap.size() >= 128) groupMap.remove(groupMap.keySet().iterator().next());
            groupMap.put(groupName, gs);
        }
        gs.lastSeenMs = nowMs;
        if (resultType == RESULT_BLOCKED) gs.filteredCount++;
        else if (resultType == RESULT_CACHED) gs.cachedCount++;
        else gs.allowedCount++;

        DomainStat old = gs.domains.get(domain);
        DomainStat current = new DomainStat(domain,resultType,ts,category);
        if (old != null) current.hits = old.hits+1;
        else if (gs.domains.size() >= 100) gs.domains.remove(gs.domains.keySet().iterator().next());
        gs.domains.put(domain,current);
    }

    private void notifyVpnState(boolean isRunning) {
        mainHandler.post(() -> {
            android.service.quicksettings.TileService.requestListeningState(this,
                    new android.content.ComponentName(this,ShieldTileService.class));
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

    private synchronized void updateNotification(boolean force) {
        if (!running) return;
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
                .setContentText(providerError ? "DNS unavailable. Check your connection or provider." : "Blocked: " + blockedCount.get() + " • Cached: " + cacheHitCount.get())
                .setContentIntent(contentPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, "Disconnect", stopPi).build())
                .build();
    }
}
