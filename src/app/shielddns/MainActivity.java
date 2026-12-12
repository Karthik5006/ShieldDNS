package app.shielddns;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Production ShieldDNS UI:
 * - Calm, uncluttered 4-tab layout: Shield | DNS | Activity | Settings
 * - ViewHolder-recycled ListViews for 60fps scrolling & low memory
 * - Centralized UiTheme design tokens and dark native modals
 */
public final class MainActivity extends Activity implements DnsVpnService.UiListener {

    private static final int REQ_VPN = 301;
    private static final int REQ_NOTIF = 302;

    private BlocklistManager blocklist;
    private SettingsStore.Config cfg;

    private View tabHome;
    private View tabDns;
    private View tabActivity;
    private View tabSettings;
    private final TextView[] navBtns = new TextView[4];

    // Shield Home tab
    private ShieldOrbView shieldOrb;
    private TextView statusTitle;
    private TextView statusSub;
    private TextView statBlocked;
    private TextView statAllowed;
    private TextView statCached;
    private TextView homeProviderValue;
    private TextView homeProtocolValue;

    // DNS tab
    private final List<LinearLayout> presetCards = new ArrayList<>();
    private final List<TextView> presetCheckmarks = new ArrayList<>();
    private final List<TextView> presetPings = new ArrayList<>();
    private TextView btnSpeedTest;
    private EditText inputCustomIp;
    private EditText inputCustomDoh;
    private LinearLayout customDnsCard;

    // Activity tab
    private final List<DnsVpnService.QueryLogEntry> allTimeline = new ArrayList<>();
    private final List<DnsVpnService.QueryLogEntry> filteredTimeline = new ArrayList<>();
    private final List<DnsVpnService.GroupSummary> allGroups = new ArrayList<>();
    private final List<DnsVpnService.GroupSummary> filteredGroups = new ArrayList<>();
    private boolean appViewMode = true;
    private int logFilter = 0; // 0=All, 1=Blocked, 2=Allowed, 3=Cached
    private TextView btnModeApps;
    private TextView btnModeRecent;
    private final TextView[] filterChips = new TextView[4];
    private ListView activityListView;
    private GroupAdapter groupAdapter;
    private TimelineAdapter timelineAdapter;
    private TextView activityEmptyState;

    // Settings / App Bypass
    private static final class AppItem {
        final String label;
        final String pkg;
        AppItem(String label, String pkg) { this.label = label; this.pkg = pkg; }
    }
    private final List<AppItem> installedApps = new ArrayList<>();
    private TextView bypassSummaryValue;
    private TextView blocklistSummaryValue;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        blocklist = new BlocklistManager(this);
        cfg = SettingsStore.load(this);

        View root = buildRootUi();
        applySystemInsets(root);
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }

        BlocklistUpdater.scheduleAutoUpdate(this, cfg.autoUpdateLists);
        loadInstalledAppsAsync();
    }

    private void applySystemInsets(View root) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                v.setPadding(
                        insets.getSystemWindowInsetLeft(),
                        insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(),
                        insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        DnsVpnService.addUiListener(this);
        if (shieldOrb != null && DnsVpnService.isRunning()) shieldOrb.startPulse();
        refreshProviderViews();
    }

    @Override
    protected void onPause() {
        DnsVpnService.removeUiListener(this);
        if (shieldOrb != null) shieldOrb.stopPulse();
        super.onPause();
    }

    private void onShieldClicked() {
        if (DnsVpnService.isRunning()) {
            Intent stop = new Intent(this, DnsVpnService.class);
            stop.setAction(DnsVpnService.ACTION_STOP);
            startService(stop);
            return;
        }
        if (!SettingsStore.isDisclosureAccepted(this)) {
            showVpnDisclosureModal(true);
        } else {
            prepareAndStartVpn();
        }
    }

    private void prepareAndStartVpn() {
        Intent prep = VpnService.prepare(this);
        if (prep != null) startActivityForResult(prep, REQ_VPN);
        else startVpnService();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN && resultCode == RESULT_OK) startVpnService();
    }

    private void startVpnService() {
        Intent start = new Intent(this, DnsVpnService.class);
        start.setAction(DnsVpnService.ACTION_START);
        startForegroundService(start);
    }

    private void persistConfig(boolean restartVpn) {
        DnsVpnService.applyConfig(this, cfg);
        refreshProviderViews();
        if (restartVpn && DnsVpnService.isRunning()) {
            Intent restart = new Intent(this, DnsVpnService.class);
            restart.setAction(DnsVpnService.ACTION_RESTART);
            startForegroundService(restart);
        }
    }

    // ================= ROOT LAYOUT =================

    private View buildRootUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiTheme.BG_ROOT);

        // Minimal App Bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(14), dp(20), dp(10));

        TextView brand = new TextView(this);
        brand.setText("ShieldDNS");
        brand.setTextColor(UiTheme.TEXT_PRIMARY);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);

        FrameLayout content = new FrameLayout(this);
        tabHome = buildHomeTab();
        tabDns = buildDnsTab();
        tabActivity = buildActivityTab();
        tabSettings = buildSettingsTab();
        content.addView(tabHome);
        content.addView(tabDns);
        content.addView(tabActivity);
        content.addView(tabSettings);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Clean 4-Tab Bottom Bar
        root.addView(UiTheme.horizontalDivider(this), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(0xFF0C121D);
        nav.setPadding(dp(10), dp(8), dp(10), dp(8));

        String[] labels = {"Shield", "DNS", "Activity", "Settings"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView btn = new TextView(this);
            btn.setText(labels[i]);
            btn.setGravity(Gravity.CENTER);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setPadding(dp(4), dp(10), dp(4), dp(10));
            btn.setOnClickListener(v -> switchTab(idx));
            navBtns[i] = btn;
            nav.addView(btn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(nav);

        switchTab(0);
        return root;
    }

    private void switchTab(int idx) {
        tabHome.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        tabDns.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        tabActivity.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        tabSettings.setVisibility(idx == 3 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 4; i++) {
            boolean sel = (i == idx);
            navBtns[i].setTextColor(sel ? UiTheme.EMERALD : UiTheme.TEXT_SECONDARY);
            navBtns[i].setBackground(sel ? UiTheme.rounded(this, UiTheme.BG_ELEVATED, 12, UiTheme.BORDER) : null);
        }
    }

    // ================= TAB 1: SHIELD (CALM, ICONIC HOME) =================

    private View buildHomeTab() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(20), dp(14), dp(20), dp(24));

        shieldOrb = new ShieldOrbView(this);
        shieldOrb.setOnClickListener(v -> onShieldClicked());
        LinearLayout.LayoutParams orbLp = new LinearLayout.LayoutParams(dp(204), dp(204));
        orbLp.topMargin = dp(8);
        col.addView(shieldOrb, orbLp);

        statusTitle = new TextView(this);
        statusTitle.setText("Disconnected");
        statusTitle.setTextColor(UiTheme.TEXT_PRIMARY);
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        statusTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(6);
        col.addView(statusTitle, stLp);

        statusSub = new TextView(this);
        statusSub.setText("Tap to connect");
        statusSub.setTextColor(UiTheme.TEXT_SECONDARY);
        statusSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusSub.setGravity(Gravity.CENTER_HORIZONTAL);
        statusSub.setPadding(0, dp(4), 0, dp(24));
        col.addView(statusSub, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Unified 3-Metric Surface Card (Zero redundant borders)
        LinearLayout metricsCard = new LinearLayout(this);
        metricsCard.setOrientation(LinearLayout.HORIZONTAL);
        metricsCard.setGravity(Gravity.CENTER_VERTICAL);
        metricsCard.setBackground(UiTheme.rounded(this, UiTheme.BG_CARD, 16, UiTheme.BORDER));
        metricsCard.setPadding(dp(8), dp(16), dp(8), dp(16));

        statBlocked = addMetricColumn(metricsCard, "Blocked", UiTheme.RED);
        metricsCard.addView(makeVerticalDivider(), new LinearLayout.LayoutParams(dp(1), dp(32)));
        statAllowed = addMetricColumn(metricsCard, "Allowed", UiTheme.EMERALD);
        metricsCard.addView(makeVerticalDivider(), new LinearLayout.LayoutParams(dp(1), dp(32)));
        statCached = addMetricColumn(metricsCard, "Cached", UiTheme.AMBER);

        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mcLp.bottomMargin = dp(14);
        col.addView(metricsCard, mcLp);

        // Clean Active Connection Card
        LinearLayout infoCard = new LinearLayout(this);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setBackground(UiTheme.rounded(this, UiTheme.BG_CARD, 16, UiTheme.BORDER));

        LinearLayout providerRow = buildKeyValueRow("DNS Provider", "AdGuard DNS", true);
        homeProviderValue = (TextView) providerRow.getTag();
        providerRow.setOnClickListener(v -> switchTab(1));
        infoCard.addView(providerRow);

        infoCard.addView(UiTheme.horizontalDivider(this), dividerLp());

        LinearLayout protoRow = buildKeyValueRow("Protocol", "DNS-over-HTTPS", true);
        homeProtocolValue = (TextView) protoRow.getTag();
        protoRow.setOnClickListener(v -> switchTab(3));
        infoCard.addView(protoRow);

        col.addView(infoCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sv.addView(col);
        return sv;
    }

    private TextView addMetricColumn(LinearLayout parent, String label, int color) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);

        TextView val = new TextView(this);
        val.setText("0");
        val.setTextColor(color);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setGravity(Gravity.CENTER);
        col.addView(val, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(UiTheme.TEXT_SECONDARY);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lbl.setGravity(Gravity.CENTER);
        lbl.setPadding(0, dp(3), 0, 0);
        col.addView(lbl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        parent.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return val;
    }

    private View makeVerticalDivider() {
        View v = new View(this);
        v.setBackgroundColor(UiTheme.BORDER);
        return v;
    }

    private LinearLayout buildKeyValueRow(String label, String value, boolean showChevron) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(15), dp(16), dp(15));

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(UiTheme.TEXT_SECONDARY);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        row.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextColor(UiTheme.TEXT_PRIMARY);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(val);
        row.setTag(val);

        if (showChevron) {
            TextView chev = new TextView(this);
            chev.setText("  ›");
            chev.setTextColor(UiTheme.TEXT_SECONDARY);
            chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            row.addView(chev);
        }
        return row;
    }

    // ================= TAB 2: DNS PROVIDERS =================

    private View buildDnsTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(4), dp(16), dp(24));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(4), 0, dp(2), dp(12));

        TextView heading = new TextView(this);
        heading.setText("DNS Providers");
        heading.setTextColor(UiTheme.TEXT_PRIMARY);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        topBar.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnSpeedTest = UiTheme.button(this, "Test Speed", UiTheme.BG_ROOT, UiTheme.SKY, UiTheme.SKY);
        btnSpeedTest.setPadding(dp(12), dp(6), dp(12), dp(6));
        btnSpeedTest.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        btnSpeedTest.setOnClickListener(v -> runDnsSpeedTest());
        topBar.addView(btnSpeedTest);
        col.addView(topBar);

        presetCards.clear();
        presetCheckmarks.clear();
        presetPings.clear();

        for (DnsPreset p : DnsPreset.BUILT_IN) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(15), dp(13), dp(15), dp(13));
            card.setBackground(UiTheme.rounded(this, UiTheme.BG_CARD, 14, UiTheme.BORDER));
            card.setOnClickListener(v -> {
                cfg.presetId = p.id;
                persistConfig(false);
            });

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView name = new TextView(this);
            name.setText(p.name);
            name.setTextColor(UiTheme.TEXT_PRIMARY);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView ping = new TextView(this);
            ping.setTextColor(UiTheme.AMBER);
            ping.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            ping.setTypeface(Typeface.DEFAULT_BOLD);
            ping.setPadding(0, 0, dp(8), 0);
            presetPings.add(ping);
            top.addView(ping);

            top.addView(UiTheme.badge(this, p.tag, p.badgeColor));

            TextView check = new TextView(this);
            check.setText("  ✓");
            check.setTextColor(UiTheme.EMERALD);
            check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            check.setTypeface(Typeface.DEFAULT_BOLD);
            presetCheckmarks.add(check);
            top.addView(check);
            card.addView(top);

            TextView desc = new TextView(this);
            desc.setText(p.description);
            desc.setTextColor(UiTheme.TEXT_SECONDARY);
            desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            desc.setPadding(0, dp(4), 0, 0);
            card.addView(desc);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            col.addView(card, lp);
            presetCards.add(card);
        }

        // Custom DNS Card
        LinearLayout customCard = new LinearLayout(this);
        customDnsCard = customCard;
        customCard.setOrientation(LinearLayout.VERTICAL);
        customCard.setBackground(UiTheme.rounded(this, UiTheme.BG_CARD, 14, UiTheme.BORDER));
        customCard.setPadding(dp(15), dp(14), dp(15), dp(14));

        TextView cTitle = new TextView(this);
        cTitle.setText("Custom DNS");
        cTitle.setTextColor(UiTheme.TEXT_PRIMARY);
        cTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cTitle.setTypeface(Typeface.DEFAULT_BOLD);
        customCard.addView(cTitle);

        inputCustomIp = UiTheme.input(this, "IPv4 address (e.g. 45.90.28.0)", cfg.customIp);
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ipLp.topMargin = dp(10);
        customCard.addView(inputCustomIp, ipLp);

        inputCustomDoh = UiTheme.input(this, "DoH URL (optional)", cfg.customDoh);
        LinearLayout.LayoutParams dohLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dohLp.topMargin = dp(8);
        customCard.addView(inputCustomDoh, dohLp);

        TextView btnSaveCustom = UiTheme.button(this, "Use Custom DNS", UiTheme.BG_ROOT, UiTheme.SKY, UiTheme.SKY);
        btnSaveCustom.setOnClickListener(v -> {
            String ip = inputCustomIp.getText().toString().trim();
            String doh = inputCustomDoh.getText().toString().trim();
            if (ip.isEmpty() && !doh.startsWith("https://")) {
                Toast.makeText(this, "Enter an IPv4 address or https:// URL", Toast.LENGTH_SHORT).show();
                return;
            }
            cfg.customIp = ip;
            cfg.customDoh = doh;
            cfg.presetId = "custom";
            persistConfig(false);
            Toast.makeText(this, "Custom DNS saved", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(10);
        customCard.addView(btnSaveCustom, btnLp);

        col.addView(customCard);
        sv.addView(col);
        return sv;
    }

    private void runDnsSpeedTest() {
        btnSpeedTest.setText("Testing...");
        btnSpeedTest.setEnabled(false);
        final byte[] probe = new byte[]{
                0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x07, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 0x03, 'c', 'o', 'm', 0x00,
                0x00, 0x01, 0x00, 0x01
        };
        new Thread(() -> {
            for (int i = 0; i < DnsPreset.BUILT_IN.size(); i++) {
                final int idx = i;
                DnsPreset p = DnsPreset.BUILT_IN.get(i);
                String result;
                try (DatagramSocket sock = new DatagramSocket()) {
                    sock.setSoTimeout(1500);
                    long t0 = System.nanoTime();
                    sock.send(new DatagramPacket(probe, probe.length, InetAddress.getByName(p.primaryIp), 53));
                    byte[] buf = new byte[512];
                    sock.receive(new DatagramPacket(buf, buf.length));
                    result = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L) + " ms";
                } catch (Exception e) {
                    result = "—";
                }
                final String finalRes = result;
                runOnUiThread(() -> {
                    if (idx < presetPings.size()) presetPings.get(idx).setText(finalRes);
                });
            }
            runOnUiThread(() -> {
                btnSpeedTest.setText("Test Speed");
                btnSpeedTest.setEnabled(true);
            });
        }, "ShieldDNS-Ping").start();
    }

    // ================= TAB 3: ACTIVITY =================

    private View buildActivityTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(4), dp(16), dp(8));

        // Top Row: Segmented Toggle (Apps | Recent) + Add Rule (+)
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(UiTheme.rounded(this, UiTheme.BG_CARD, 12, UiTheme.BORDER));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));

        btnModeApps = makeSegmentBtn("Apps", v -> setActivityMode(true));
        btnModeRecent = makeSegmentBtn("Recent", v -> setActivityMode(false));
        seg.addView(btnModeApps, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        seg.addView(btnModeRecent, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(seg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnAddRule = UiTheme.button(this, "+ Rule", UiTheme.SKY, UiTheme.BG_CARD, UiTheme.BORDER);
        btnAddRule.setPadding(dp(12), dp(9), dp(12), dp(9));
        btnAddRule.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btnAddRule.setOnClickListener(v -> showAddRuleModal());
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.leftMargin = dp(8);
        topRow.addView(btnAddRule, arLp);
        col.addView(topRow);

        // Filter Chips + Clear
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        frLp.topMargin = dp(10);
        frLp.bottomMargin = dp(10);

        String[] names = {"All", "Blocked", "Allowed", "Cached"};
        for (int i = 0; i < 4; i++) {
            final int fIdx = i;
            TextView chip = new TextView(this);
            chip.setText(names[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setPadding(dp(10), dp(5), dp(10), dp(5));
            chip.setTextColor(i == 0 ? UiTheme.BG_ROOT : UiTheme.TEXT_SECONDARY);
            chip.setBackground(UiTheme.rounded(this, i == 0 ? UiTheme.EMERALD : UiTheme.BG_CARD, 14,
                    i == 0 ? UiTheme.EMERALD : UiTheme.BORDER));
            chip.setOnClickListener(v -> {
                logFilter = fIdx;
                for (int j = 0; j < 4; j++) {
                    boolean active = (j == fIdx);
                    filterChips[j].setTextColor(active ? UiTheme.BG_ROOT : UiTheme.TEXT_SECONDARY);
                    filterChips[j].setBackground(UiTheme.rounded(this, active ? UiTheme.EMERALD : UiTheme.BG_CARD, 14,
                            active ? UiTheme.EMERALD : UiTheme.BORDER));
                }
                applyLogFilter();
            });
            filterChips[i] = chip;
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.rightMargin = dp(6);
            filterRow.addView(chip, cLp);
        }

        filterRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView btnClear = new TextView(this);
        btnClear.setText("Clear");
        btnClear.setTextColor(UiTheme.TEXT_SECONDARY);
        btnClear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btnClear.setPadding(dp(6), dp(4), dp(2), dp(4));
        btnClear.setOnClickListener(v -> DnsVpnService.clearLogsAndStats());
        filterRow.addView(btnClear);
        col.addView(filterRow, frLp);

        FrameLayout listWrap = new FrameLayout(this);
        activityListView = new ListView(this);
        activityListView.setDivider(null);
        activityListView.setDividerHeight(dp(7));
        groupAdapter = new GroupAdapter();
        timelineAdapter = new TimelineAdapter();
        activityListView.setOnItemClickListener((parent, view, pos, id) -> {
            if (appViewMode) {
                if (pos >= 0 && pos < filteredGroups.size()) showGroupModal(filteredGroups.get(pos));
            } else {
                if (pos >= 0 && pos < filteredTimeline.size()) showDomainRuleModal(filteredTimeline.get(pos).domain);
            }
        });
        listWrap.addView(activityListView);

        activityEmptyState = new TextView(this);
        activityEmptyState.setText("No activity yet");
        activityEmptyState.setTextColor(UiTheme.TEXT_SECONDARY);
        activityEmptyState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        activityEmptyState.setGravity(Gravity.CENTER);
        listWrap.addView(activityEmptyState);

        col.addView(listWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setActivityMode(true);
        return col;
    }

    private TextView makeSegmentBtn(String label, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(8), dp(7), dp(8), dp(7));
        tv.setOnClickListener(click);
        return tv;
    }

    private void setActivityMode(boolean appsMode) {
        appViewMode = appsMode;
        btnModeApps.setTextColor(appsMode ? UiTheme.BG_ROOT : UiTheme.TEXT_SECONDARY);
        btnModeApps.setBackground(appsMode ? UiTheme.rounded(this, UiTheme.SKY, 9, UiTheme.SKY) : null);
        btnModeRecent.setTextColor(!appsMode ? UiTheme.BG_ROOT : UiTheme.TEXT_SECONDARY);
        btnModeRecent.setBackground(!appsMode ? UiTheme.rounded(this, UiTheme.SKY, 9, UiTheme.SKY) : null);
        activityListView.setAdapter(appsMode ? groupAdapter : timelineAdapter);
        applyLogFilter();
    }

    // ================= TAB 4: SETTINGS =================

    private View buildSettingsTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(4), dp(16), dp(24));

        // Section 1: Connection
        col.addView(sectionHeader("Connection"));
        LinearLayout connCard = settingsCard();
        addSettingSwitch(connCard, "Encrypted DNS (DoH)", cfg.useDoh, v -> { cfg.useDoh = v; persistConfig(false); });
        connCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(connCard, "DNS Caching", cfg.cacheEnabled, v -> { cfg.cacheEnabled = v; persistConfig(false); });
        connCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(connCard, "Connect on Boot", cfg.autoStartOnBoot, v -> { cfg.autoStartOnBoot = v; persistConfig(false); });
        col.addView(connCard);

        // Section 2: Filtering
        col.addView(sectionHeader("Filtering"));
        LinearLayout filtCard = settingsCard();
        addSettingSwitch(filtCard, "Ads", cfg.blockAds, v -> { cfg.blockAds = v; persistConfig(false); });
        filtCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(filtCard, "Trackers", cfg.blockTrackers, v -> { cfg.blockTrackers = v; persistConfig(false); });
        filtCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(filtCard, "Social Trackers", cfg.blockSocial, v -> { cfg.blockSocial = v; persistConfig(false); });
        filtCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(filtCard, "Device Telemetry", cfg.blockOem, v -> { cfg.blockOem = v; persistConfig(false); });
        col.addView(filtCard);

        // Section 3: Blocklists
        col.addView(sectionHeader("Blocklists"));
        LinearLayout listsCard = settingsCard();
        addSettingSwitch(listsCard, "Auto-Update Lists", cfg.autoUpdateLists, v -> {
            cfg.autoUpdateLists = v;
            persistConfig(false);
            BlocklistUpdater.scheduleAutoUpdate(this, v);
        });
        listsCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        LinearLayout dbRow = buildKeyValueRow("Blocklist Database", "", true);
        blocklistSummaryValue = (TextView) dbRow.getTag();
        dbRow.setOnClickListener(v -> showBlocklistModal());
        listsCard.addView(dbRow);
        col.addView(listsCard);

        // Section 3: App Bypass & Privacy
        col.addView(sectionHeader("General"));
        LinearLayout genCard = settingsCard();
        LinearLayout bypassRow = buildKeyValueRow("App Bypass", cfg.bypassedApps.size() + " apps", true);
        bypassSummaryValue = (TextView) bypassRow.getTag();
        bypassRow.setOnClickListener(v -> showAppBypassModal());
        genCard.addView(bypassRow);

        genCard.addView(UiTheme.horizontalDivider(this), dividerLp());

        LinearLayout privRow = buildKeyValueRow("Privacy & Disclosure", "", true);
        privRow.setOnClickListener(v -> showVpnDisclosureModal(false));
        genCard.addView(privRow);

        col.addView(genCard);
        sv.addView(col);
        return sv;
    }

    private TextView sectionHeader(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(UiTheme.TEXT_SECONDARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(4), dp(14), dp(4), dp(8));
        return tv;
    }

    private LinearLayout settingsCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_CARD, 14, UiTheme.BORDER));
        return card;
    }

    private LinearLayout.LayoutParams dividerLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.leftMargin = dp(16);
        lp.rightMargin = dp(16);
        return lp;
    }

    private void addSettingSwitch(LinearLayout parent, String label, boolean initial, java.util.function.Consumer<Boolean> onChange) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(UiTheme.TEXT_PRIMARY);
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        sw.setChecked(initial);
        sw.setPadding(dp(16), dp(14), dp(16), dp(14));
        sw.setOnCheckedChangeListener((b, checked) -> onChange.accept(checked));
        parent.addView(sw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    // ================= MODALS =================

    private void showVpnDisclosureModal(boolean startOnContinue) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_MODAL, 18, UiTheme.BORDER_MODAL));
        card.setPadding(dp(20), dp(20), dp(20), dp(18));

        TextView title = new TextView(this);
        title.setText("Local DNS Connection");
        title.setTextColor(UiTheme.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, 0, 0, dp(10));
        card.addView(title);

        TextView body = new TextView(this);
        body.setText("ShieldDNS uses Android's local VpnService to route DNS requests through your chosen DNS provider.\n\n"
                + "• Only DNS lookups are handled — regular traffic stays direct.\n"
                + "• No remote VPN servers and no data collection.");
        body.setTextColor(UiTheme.TEXT_SECONDARY);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(0, 0, 0, dp(18));
        card.addView(body);

        Dialog dlg = UiTheme.modal(this, card);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);

        TextView btnClose = UiTheme.button(this, "Close", UiTheme.TEXT_SECONDARY, UiTheme.BG_ELEVATED, UiTheme.BORDER);
        btnClose.setOnClickListener(v -> dlg.dismiss());
        row.addView(btnClose);

        if (startOnContinue || !DnsVpnService.isRunning()) {
            TextView btnOk = UiTheme.button(this, "Continue", UiTheme.BG_ROOT, UiTheme.EMERALD, UiTheme.EMERALD);
            btnOk.setOnClickListener(v -> {
                SettingsStore.setDisclosureAccepted(this);
                dlg.dismiss();
                prepareAndStartVpn();
            });
            LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            okLp.leftMargin = dp(10);
            row.addView(btnOk, okLp);
        }
        card.addView(row);
        dlg.show();
    }

    private void showAddRuleModal() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_MODAL, 18, UiTheme.BORDER_MODAL));
        card.setPadding(dp(20), dp(20), dp(20), dp(18));

        TextView title = new TextView(this);
        title.setText("Add Domain Rule");
        title.setTextColor(UiTheme.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, 0, 0, dp(12));
        card.addView(title);

        EditText input = UiTheme.input(this, "example.com", "");
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inLp.bottomMargin = dp(14);
        card.addView(input, inLp);

        Dialog dlg = UiTheme.modal(this, card);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView btnBlock = UiTheme.button(this, "Block", UiTheme.TEXT_PRIMARY, UiTheme.RED, UiTheme.RED);
        btnBlock.setOnClickListener(v -> {
            String d = input.getText().toString().trim();
            if (!d.isEmpty()) {
                if (DomainClassifier.isEssential(d)) {
                    dlg.dismiss();
                    showDomainRuleModal(d);
                    return;
                }
                getActiveBlocklist().addBlockedDomain(d);
                dlg.dismiss();
                Toast.makeText(this, "Blocked " + d, Toast.LENGTH_SHORT).show();
            }
        });
        TextView btnAllow = UiTheme.button(this, "Allow", UiTheme.BG_ROOT, UiTheme.EMERALD, UiTheme.EMERALD);
        btnAllow.setOnClickListener(v -> {
            String d = input.getText().toString().trim();
            if (!d.isEmpty()) {
                getActiveBlocklist().addAllowedDomain(d);
                dlg.dismiss();
                Toast.makeText(this, "Allowed " + d, Toast.LENGTH_SHORT).show();
            }
        });

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = dp(6);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.leftMargin = dp(6);
        row.addView(btnBlock, lp1);
        row.addView(btnAllow, lp2);
        card.addView(row);

        dlg.show();
    }

    private void showDomainRuleModal(String domain) {
        if (domain == null || domain.isEmpty() || domain.startsWith("(")) return;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_MODAL, 18, UiTheme.BORDER_MODAL));
        card.setPadding(dp(20), dp(20), dp(20), dp(18));

        DomainClassifier.Category cat = getActiveBlocklist().classify(domain);
        DomainClassifier.EssentialWarning warning = DomainClassifier.getBlockWarning(domain);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, dp(12));

        TextView title = new TextView(this);
        title.setText(domain);
        title.setTextColor(UiTheme.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        headerRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout.LayoutParams catLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        catLp.leftMargin = dp(8);
        headerRow.addView(UiTheme.badge(this, cat.label, cat.color), catLp);
        card.addView(headerRow);

        if (warning != null) {
            LinearLayout warnBox = new LinearLayout(this);
            warnBox.setOrientation(LinearLayout.VERTICAL);
            warnBox.setBackground(UiTheme.rounded(this, 0xFF231B0E, 12, UiTheme.AMBER));
            warnBox.setPadding(dp(12), dp(10), dp(12), dp(10));

            TextView wTitle = new TextView(this);
            wTitle.setText("May break apps • " + warning.title);
            wTitle.setTextColor(UiTheme.AMBER);
            wTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            wTitle.setTypeface(Typeface.DEFAULT_BOLD);
            warnBox.addView(wTitle);

            TextView wDesc = new TextView(this);
            wDesc.setText(warning.detail);
            wDesc.setTextColor(UiTheme.TEXT_SECONDARY);
            wDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            wDesc.setPadding(0, dp(3), 0, 0);
            warnBox.addView(wDesc);

            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wLp.bottomMargin = dp(12);
            card.addView(warnBox, wLp);
        }

        Dialog dlg = UiTheme.modal(this, card);

        String blockLabel = warning != null ? "Block Anyway" : "Block Domain";
        TextView btnBlock = UiTheme.button(this, blockLabel, UiTheme.TEXT_PRIMARY, UiTheme.RED, UiTheme.RED);
        btnBlock.setOnClickListener(v -> {
            getActiveBlocklist().addBlockedDomain(domain);
            dlg.dismiss();
            Toast.makeText(this, "Blocked " + domain, Toast.LENGTH_SHORT).show();
        });
        addModalStackBtn(card, btnBlock, dp(8));

        TextView btnAllow = UiTheme.button(this, "Allow Domain", UiTheme.BG_ROOT, UiTheme.EMERALD, UiTheme.EMERALD);
        btnAllow.setOnClickListener(v -> {
            getActiveBlocklist().addAllowedDomain(domain);
            dlg.dismiss();
            Toast.makeText(this, "Allowed " + domain, Toast.LENGTH_SHORT).show();
        });
        addModalStackBtn(card, btnAllow, dp(8));

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnReset = UiTheme.button(this, "Reset", UiTheme.TEXT_SECONDARY, UiTheme.BG_ELEVATED, UiTheme.BORDER);
        btnReset.setOnClickListener(v -> { getActiveBlocklist().removeCustomRule(domain); dlg.dismiss(); });
        TextView btnCancel = UiTheme.button(this, "Cancel", UiTheme.TEXT_SECONDARY, UiTheme.BG_ROOT, UiTheme.BORDER);
        btnCancel.setOnClickListener(v -> dlg.dismiss());

        LinearLayout.LayoutParams h1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        h1.rightMargin = dp(5);
        LinearLayout.LayoutParams h2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        h2.leftMargin = dp(5);
        bottomRow.addView(btnReset, h1);
        bottomRow.addView(btnCancel, h2);
        card.addView(bottomRow);

        dlg.show();
    }

    private void showGroupModal(DnsVpnService.GroupSummary group) {
        if (group == null) return;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_MODAL, 18, UiTheme.BORDER_MODAL));
        card.setPadding(dp(18), dp(18), dp(18), dp(16));

        TextView title = new TextView(this);
        title.setText(group.groupName);
        title.setTextColor(UiTheme.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        TextView summary = new TextView(this);
        summary.setText(group.filteredCount + " blocked  •  " + group.allowedCount + " allowed  •  " + group.cachedCount + " cached");
        summary.setTextColor(UiTheme.TEXT_SECONDARY);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        summary.setPadding(0, dp(3), 0, dp(12));
        card.addView(summary);

        Dialog dlg = UiTheme.modal(this, card);

        ScrollView sv = new ScrollView(this);
        LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);

        for (DnsVpnService.DomainStat ds : group.sortedDomains()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(UiTheme.rounded(this, UiTheme.BG_CARD, 10, UiTheme.BORDER));
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setOnClickListener(v -> { dlg.dismiss(); showDomainRuleModal(ds.domain); });

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            TextView dom = new TextView(this);
            dom.setText(ds.domain);
            dom.setTextColor(UiTheme.TEXT_PRIMARY);
            dom.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            dom.setSingleLine(true);
            dom.setEllipsize(TextUtils.TruncateAt.END);
            left.addView(dom);

            TextView meta = new TextView(this);
            meta.setText(formatCategoryMeta(ds.category,
                    ds.hits + (ds.hits == 1 ? " request" : " requests") + " • " + ds.lastTime));
            meta.setTextColor(UiTheme.TEXT_SECONDARY);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            left.addView(meta);
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            int c = (ds.lastResultType == DnsVpnService.RESULT_BLOCKED) ? UiTheme.RED
                    : (ds.lastResultType == DnsVpnService.RESULT_CACHED ? UiTheme.AMBER : UiTheme.EMERALD);
            String txt = (ds.lastResultType == DnsVpnService.RESULT_BLOCKED) ? "Blocked"
                    : (ds.lastResultType == DnsVpnService.RESULT_CACHED ? "Cached" : "Allowed");
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.leftMargin = dp(10);
            row.addView(UiTheme.badge(this, txt, c), bLp);

            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(6);
            listCol.addView(row, rLp);
        }
        sv.addView(listCol);
        int maxListH = (int) (getResources().getDisplayMetrics().heightPixels * 0.42f);
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH));

        TextView btnDone = UiTheme.button(this, "Done", UiTheme.TEXT_PRIMARY, UiTheme.BG_ELEVATED, UiTheme.BORDER);
        btnDone.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(12);
        card.addView(btnDone, dLp);

        dlg.show();
    }

    private void showAppBypassModal() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_MODAL, 18, UiTheme.BORDER_MODAL));
        card.setPadding(dp(18), dp(18), dp(18), dp(16));

        TextView title = new TextView(this);
        title.setText("App Bypass");
        title.setTextColor(UiTheme.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        EditText search = UiTheme.input(this, "Search apps...", "");
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(10);
        sLp.bottomMargin = dp(10);
        card.addView(search, sLp);

        List<AppItem> shown = new ArrayList<>(installedApps);
        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setDividerHeight(dp(6));
        AppBypassAdapter adapter = new AppBypassAdapter(shown);
        lv.setAdapter(adapter);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s != null ? s.toString().trim().toLowerCase(Locale.US) : "";
                shown.clear();
                for (AppItem item : installedApps) {
                    if (q.isEmpty() || item.label.toLowerCase(Locale.US).contains(q)
                            || item.pkg.toLowerCase(Locale.US).contains(q)) {
                        shown.add(item);
                    }
                }
                adapter.notifyDataSetChanged();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        int listH = (int) (getResources().getDisplayMetrics().heightPixels * 0.48f);
        card.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listH));

        Dialog dlg = UiTheme.modal(this, card);
        TextView btnDone = UiTheme.button(this, "Done", UiTheme.BG_ROOT, UiTheme.EMERALD, UiTheme.EMERALD);
        btnDone.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(12);
        card.addView(btnDone, dLp);

        dlg.show();
    }

    private void showBlocklistModal() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_MODAL, 18, UiTheme.BORDER_MODAL));
        card.setPadding(dp(20), dp(20), dp(20), dp(18));

        TextView title = new TextView(this);
        title.setText("Blocklist Database");
        title.setTextColor(UiTheme.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        TextView info = new TextView(this);
        info.setTextColor(UiTheme.TEXT_SECONDARY);
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        info.setLineSpacing(dp(3), 1f);
        info.setPadding(0, dp(8), 0, dp(16));
        card.addView(info);

        Runnable refreshModalText = () -> {
            int total = getActiveBlocklist().getTotalRuleCount();
            long lastMs = BlocklistUpdater.getLastUpdatedMs(this);
            String lastStr = lastMs > 0
                    ? new SimpleDateFormat("MMM d, HH:mm", Locale.US).format(new Date(lastMs))
                    : "Built-in only";
            info.setText(String.format(Locale.US,
                    "Active rules: %,d\nLast updated: %s\n\nUpdates run daily over Wi-Fi when battery is not low.",
                    total, lastStr));
        };
        refreshModalText.run();

        Dialog dlg = UiTheme.modal(this, card);

        TextView btnUpdate = UiTheme.button(this, "Update Now", UiTheme.BG_ROOT, UiTheme.EMERALD, UiTheme.EMERALD);
        btnUpdate.setOnClickListener(v -> {
            btnUpdate.setEnabled(false);
            btnUpdate.setText("Updating...");
            new Thread(() -> {
                BlocklistUpdater.SyncResult res = BlocklistUpdater.updateNow(this, true);
                blocklist.reloadRemoteLists();
                runOnUiThread(() -> {
                    btnUpdate.setEnabled(true);
                    btnUpdate.setText("Update Now");
                    refreshModalText.run();
                    refreshProviderViews();
                    Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
                });
            }, "ShieldDNS-ManualSync").start();
        });
        addModalStackBtn(card, btnUpdate, dp(8));

        TextView btnClose = UiTheme.button(this, "Done", UiTheme.TEXT_PRIMARY, UiTheme.BG_ELEVATED, UiTheme.BORDER);
        btnClose.setOnClickListener(v -> dlg.dismiss());
        card.addView(btnClose, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dlg.show();
    }

    private CharSequence formatCategoryMeta(DomainClassifier.Category cat, String tail) {
        DomainClassifier.Category c = cat != null ? cat : DomainClassifier.Category.UNKNOWN;
        String prefix = c.label;
        SpannableString ss = new SpannableString(prefix + " • " + tail);
        ss.setSpan(new ForegroundColorSpan(c.color), 0, prefix.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ss;
    }

    private void addModalStackBtn(LinearLayout parent, View btn, int bottomMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = bottomMarginPx;
        parent.addView(btn, lp);
    }

    // ================= DATA & STATE UPDATES =================

    private void loadInstalledAppsAsync() {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved = pm.queryIntentActivities(mainIntent, 0);
            Set<String> seen = new HashSet<>();
            List<AppItem> list = new ArrayList<>();
            for (ResolveInfo ri : resolved) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(getPackageName()) || seen.contains(pkg)) continue;
                seen.add(pkg);
                CharSequence lbl = ri.loadLabel(pm);
                list.add(new AppItem(lbl != null ? lbl.toString() : pkg, pkg));
            }
            Collections.sort(list, Comparator.comparing(a -> a.label.toLowerCase(Locale.US)));
            runOnUiThread(() -> {
                installedApps.clear();
                installedApps.addAll(list);
            });
        }, "ShieldDNS-Apps").start();
    }

    private void applyLogFilter() {
        filteredTimeline.clear();
        for (DnsVpnService.QueryLogEntry e : allTimeline) {
            if (logFilter == 1 && e.resultType != DnsVpnService.RESULT_BLOCKED) continue;
            if (logFilter == 2 && e.resultType != DnsVpnService.RESULT_ALLOWED) continue;
            if (logFilter == 3 && e.resultType != DnsVpnService.RESULT_CACHED) continue;
            filteredTimeline.add(e);
        }

        filteredGroups.clear();
        for (DnsVpnService.GroupSummary g : allGroups) {
            if (logFilter == 1 && g.filteredCount == 0) continue;
            if (logFilter == 2 && g.allowedCount == 0) continue;
            if (logFilter == 3 && g.cachedCount == 0) continue;
            filteredGroups.add(g);
        }

        if (groupAdapter != null) groupAdapter.notifyDataSetChanged();
        if (timelineAdapter != null) timelineAdapter.notifyDataSetChanged();
        if (activityEmptyState != null) {
            boolean empty = appViewMode ? filteredGroups.isEmpty() : filteredTimeline.isEmpty();
            activityEmptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        }
    }

    private BlocklistManager getActiveBlocklist() {
        DnsVpnService s = DnsVpnService.getInstance();
        return (s != null && s.getBlocklistManager() != null) ? s.getBlocklistManager() : blocklist;
    }

    private void refreshProviderViews() {
        String name = "custom".equals(cfg.presetId)
                ? "Custom DNS" : DnsPreset.findById(cfg.presetId).name;
        if (homeProviderValue != null) homeProviderValue.setText(name);
        if (homeProtocolValue != null) homeProtocolValue.setText(cfg.useDoh ? "DNS-over-HTTPS" : "UDP");
        if (statusSub != null && DnsVpnService.isRunning()) {
            statusSub.setText(name + " • " + (cfg.useDoh ? "DoH" : "UDP"));
        }
        if (bypassSummaryValue != null) {
            int n = cfg.bypassedApps.size();
            bypassSummaryValue.setText(n == 0 ? "None" : (n + (n == 1 ? " app" : " apps")));
        }
        if (blocklistSummaryValue != null) {
            blocklistSummaryValue.setText(String.format(Locale.US, "%,d rules", getActiveBlocklist().getTotalRuleCount()));
        }
        for (int i = 0; i < DnsPreset.BUILT_IN.size() && i < presetCards.size(); i++) {
            boolean active = DnsPreset.BUILT_IN.get(i).id.equals(cfg.presetId);
            presetCards.get(i).setBackground(UiTheme.rounded(
                    this, active ? UiTheme.BG_ELEVATED : UiTheme.BG_CARD, 14, active ? UiTheme.EMERALD : UiTheme.BORDER));
            presetCheckmarks.get(i).setVisibility(active ? View.VISIBLE : View.GONE);
        }
        if (customDnsCard != null) {
            boolean customActive = "custom".equals(cfg.presetId);
            customDnsCard.setBackground(UiTheme.rounded(
                    this, customActive ? UiTheme.BG_ELEVATED : UiTheme.BG_CARD, 14, customActive ? UiTheme.EMERALD : UiTheme.BORDER));
        }
    }

    @Override
    public void onVpnStateChanged(boolean running) {
        if (shieldOrb != null) shieldOrb.setProtected(running);
        if (running) {
            String name = "custom".equals(cfg.presetId)
                    ? "Custom DNS" : DnsPreset.findById(cfg.presetId).name;
            statusTitle.setText("Protected");
            statusTitle.setTextColor(UiTheme.EMERALD);
            statusSub.setText(name + " • " + (cfg.useDoh ? "DoH" : "UDP"));
        } else {
            statusTitle.setText("Disconnected");
            statusTitle.setTextColor(UiTheme.TEXT_PRIMARY);
            statusSub.setText("Tap to connect");
        }
    }

    @Override
    public void onStatsUpdated(long blocked, long allowed, long cacheHits) {
        statBlocked.setText(String.valueOf(blocked));
        statAllowed.setText(String.valueOf(allowed));
        statCached.setText(String.valueOf(cacheHits));
    }

    @Override
    public void onLogUpdated(List<DnsVpnService.QueryLogEntry> timeline, List<DnsVpnService.GroupSummary> groups) {
        allTimeline.clear();
        allTimeline.addAll(timeline);
        allGroups.clear();
        allGroups.addAll(groups);
        applyLogFilter();
    }

    // ================= VIEWHOLDER-RECYCLED ADAPTERS =================

    private final class GroupAdapter extends BaseAdapter {
        private final class Holder {
            TextView name, blockedBadge, okBadge, preview;
        }
        @Override public int getCount() { return filteredGroups.size(); }
        @Override public Object getItem(int pos) { return filteredGroups.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            Holder h;
            if (convertView == null) {
                LinearLayout card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(14), dp(12), dp(14), dp(12));
                card.setBackground(UiTheme.rounded(MainActivity.this, UiTheme.BG_CARD, 12, UiTheme.BORDER));

                LinearLayout top = new LinearLayout(MainActivity.this);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);

                h = new Holder();
                h.name = new TextView(MainActivity.this);
                h.name.setTextColor(UiTheme.TEXT_PRIMARY);
                h.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                h.name.setTypeface(Typeface.DEFAULT_BOLD);
                h.name.setSingleLine(true);
                h.name.setEllipsize(TextUtils.TruncateAt.END);
                top.addView(h.name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                h.blockedBadge = UiTheme.badge(MainActivity.this, "", UiTheme.RED);
                LinearLayout.LayoutParams blLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blLp.leftMargin = dp(8);
                top.addView(h.blockedBadge, blLp);

                h.okBadge = UiTheme.badge(MainActivity.this, "", UiTheme.EMERALD);
                LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                oLp.leftMargin = dp(5);
                top.addView(h.okBadge, oLp);
                card.addView(top);

                h.preview = new TextView(MainActivity.this);
                h.preview.setTextColor(UiTheme.TEXT_SECONDARY);
                h.preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                h.preview.setSingleLine(true);
                h.preview.setEllipsize(TextUtils.TruncateAt.END);
                h.preview.setPadding(0, dp(4), 0, 0);
                card.addView(h.preview);

                card.setTag(h);
                convertView = card;
            } else {
                h = (Holder) convertView.getTag();
            }

            DnsVpnService.GroupSummary g = filteredGroups.get(pos);
            h.name.setText(g.groupName);
            h.blockedBadge.setVisibility(g.filteredCount > 0 ? View.VISIBLE : View.GONE);
            h.blockedBadge.setText(g.filteredCount + " blocked");
            h.okBadge.setVisibility(g.allowedCount > 0 ? View.VISIBLE : View.GONE);
            h.okBadge.setText(g.allowedCount + " ok");

            List<DnsVpnService.DomainStat> sorted = g.sortedDomains();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(2, sorted.size()); i++) {
                if (i > 0) sb.append("  •  ");
                sb.append(sorted.get(i).domain);
                if (sorted.get(i).hits > 1) sb.append(" (×").append(sorted.get(i).hits).append(")");
            }
            if (sorted.size() > 2) sb.append("  +").append(sorted.size() - 2);
            h.preview.setText(sb.toString());
            return convertView;
        }
    }

    private final class TimelineAdapter extends BaseAdapter {
        private final class Holder {
            TextView dom, meta, pill;
        }
        @Override public int getCount() { return filteredTimeline.size(); }
        @Override public Object getItem(int pos) { return filteredTimeline.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            Holder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                row.setBackground(UiTheme.rounded(MainActivity.this, UiTheme.BG_CARD, 10, UiTheme.BORDER));

                LinearLayout left = new LinearLayout(MainActivity.this);
                left.setOrientation(LinearLayout.VERTICAL);

                h = new Holder();
                h.dom = new TextView(MainActivity.this);
                h.dom.setTextColor(UiTheme.TEXT_PRIMARY);
                h.dom.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                h.dom.setSingleLine(true);
                h.dom.setEllipsize(TextUtils.TruncateAt.END);
                left.addView(h.dom);

                h.meta = new TextView(MainActivity.this);
                h.meta.setTextColor(UiTheme.TEXT_SECONDARY);
                h.meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                left.addView(h.meta);
                row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                h.pill = UiTheme.badge(MainActivity.this, "", UiTheme.EMERALD);
                LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                pLp.leftMargin = dp(10);
                row.addView(h.pill, pLp);

                row.setTag(h);
                convertView = row;
            } else {
                h = (Holder) convertView.getTag();
            }

            DnsVpnService.QueryLogEntry e = filteredTimeline.get(pos);
            h.dom.setText(e.count > 1 ? (e.domain + "  ×" + e.count) : e.domain);
            h.meta.setText(formatCategoryMeta(e.category, e.groupName + " • " + e.time + " • " + e.latencyMs + " ms"));

            int color = (e.resultType == DnsVpnService.RESULT_BLOCKED) ? UiTheme.RED
                    : (e.resultType == DnsVpnService.RESULT_CACHED ? UiTheme.AMBER : UiTheme.EMERALD);
            String txt = (e.resultType == DnsVpnService.RESULT_BLOCKED) ? "Blocked"
                    : (e.resultType == DnsVpnService.RESULT_CACHED ? "Cached" : "Allowed");
            h.pill.setText(txt);
            h.pill.setTextColor(color);
            h.pill.setBackground(UiTheme.rounded(MainActivity.this, UiTheme.BG_ROOT, 8, color));
            return convertView;
        }
    }

    private final class AppBypassAdapter extends BaseAdapter {
        private final List<AppItem> items;
        private final class Holder {
            TextView name, pkg;
            CheckBox cb;
        }
        AppBypassAdapter(List<AppItem> items) { this.items = items; }
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int pos) { return items.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            Holder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));

                LinearLayout left = new LinearLayout(MainActivity.this);
                left.setOrientation(LinearLayout.VERTICAL);

                h = new Holder();
                h.name = new TextView(MainActivity.this);
                h.name.setTextColor(UiTheme.TEXT_PRIMARY);
                h.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                h.name.setTypeface(Typeface.DEFAULT_BOLD);
                h.name.setSingleLine(true);
                h.name.setEllipsize(TextUtils.TruncateAt.END);
                left.addView(h.name);

                h.pkg = new TextView(MainActivity.this);
                h.pkg.setTextColor(UiTheme.TEXT_SECONDARY);
                h.pkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                h.pkg.setSingleLine(true);
                h.pkg.setEllipsize(TextUtils.TruncateAt.END);
                left.addView(h.pkg);
                row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                h.cb = new CheckBox(MainActivity.this);
                row.addView(h.cb);

                row.setTag(h);
                convertView = row;
            } else {
                h = (Holder) convertView.getTag();
            }

            AppItem item = items.get(pos);
            boolean bypassed = cfg.bypassedApps.contains(item.pkg);
            convertView.setBackground(UiTheme.rounded(MainActivity.this,
                    bypassed ? UiTheme.BG_ELEVATED : UiTheme.BG_CARD, 10, bypassed ? UiTheme.SKY : UiTheme.BORDER));
            h.name.setText(item.label);
            h.pkg.setText(item.pkg);
            h.cb.setChecked(bypassed);

            View.OnClickListener toggle = v -> {
                boolean next = !cfg.bypassedApps.contains(item.pkg);
                if (next) cfg.bypassedApps.add(item.pkg);
                else cfg.bypassedApps.remove(item.pkg);
                persistConfig(true);
                notifyDataSetChanged();
            };
            h.cb.setOnClickListener(toggle);
            convertView.setOnClickListener(toggle);
            return convertView;
        }
    }

    private int dp(int v) {
        return UiTheme.dp(this, v);
    }
}
