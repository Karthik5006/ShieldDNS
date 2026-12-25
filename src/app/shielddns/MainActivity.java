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


    private SettingsStore.Config cfg;

    private View tabHome;
    private View tabDns;
    private View tabActivity;
    private View tabSettings;
    private final TextView[] navBtns = new TextView[4];

    // Shield Home tab
    private ShieldOrbView shieldOrb;
    private TextView statusTitle;
    private TextView statusSub, totalQueries, brand;

    private Switch encryptedSwitch;
    private int selectedTab;
    private String searchTerm = "";
    private EditText searchLogs;
    private Switch review;
    private final int[] icons = { R.drawable.shield, R.drawable.dns, R.drawable.activity, R.drawable.settings };

    private android.graphics.drawable.Drawable icon(int id, int color, int size) {
        android.graphics.drawable.Drawable drawable = getDrawable(id).mutate();
        drawable.setBounds(0,0,dp(size),dp(size));
        drawable.setTint(color);
        return drawable;
    }

    private void lead(TextView view, int id, int color) {
        view.setCompoundDrawables(icon(id,color,20), null,null,null);
        view.setCompoundDrawablePadding(dp(10));
        view.setGravity(Gravity.CENTER_VERTICAL);
    }

    private TextView label(String title, int size, int color) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        UiTheme.apply(this);
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(UiTheme.BG_ROOT);
        if (UiTheme.mode(this)!=2 || Build.VERSION.SDK_INT>=27) {
            getWindow().setNavigationBarColor(UiTheme.BG_ROOT);
            if (UiTheme.mode(this)==2) getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        FilterUpdates.init(this);
        cfg = SettingsStore.load(this);

        View root = buildRootUi();
        applySystemInsets(root);
        setContentView(root);

        if (savedInstanceState != null) switchTab(savedInstanceState.getInt("tab"));

    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("tab",selectedTab);
    }

    private void applySystemInsets(View root) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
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
        if (Build.VERSION.SDK_INT >= 28) {
            android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
            android.net.LinkProperties link = cm.getLinkProperties(cm.getActiveNetwork());
            privateDnsWarning.setVisibility(link != null && link.getPrivateDnsServerName() != null
                    ? View.VISIBLE : View.GONE);
        }
        FilterUpdates.listen(refreshFilters);
        refreshFilters.run();
        DnsVpnService.addUiListener(this);

        refreshProviderViews();
    }

    @Override
    protected void onPause() {
        FilterUpdates.remove(refreshFilters);
        DnsVpnService.removeUiListener(this);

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
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !getPreferences(0).getBoolean("asked",false)) {
            getPreferences(0).edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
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
        header.setPadding(dp(20), dp(7), dp(16), dp(7));

        brand = new TextView(this);
        brand.setText("ShieldDNS");
        brand.setTextColor(UiTheme.TEXT_PRIMARY);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView rules = UiTheme.button(this, "Rules", UiTheme.TEXT_PRIMARY, UiTheme.BG_CARD, UiTheme.BORDER);
        lead(rules,R.drawable.rules,UiTheme.TEXT_PRIMARY);
        rules.setPadding(dp(13),0,dp(13),0);
        rules.setOnClickListener(v -> showRules());
        header.addView(rules);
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
        nav.setBackgroundColor(UiTheme.BG_ROOT);
        nav.setPadding(dp(10), dp(8), dp(10), dp(8));

        String[] labels = {"Shield", "DNS", "Activity", "Settings"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView btn = new TextView(this);
            btn.setText(labels[i]);
            btn.setGravity(Gravity.CENTER);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setPadding(dp(1), dp(6), dp(1), dp(6));
            btn.setFocusable(true);
            btn.setCompoundDrawablePadding(dp(4));
            btn.setOnClickListener(v -> switchTab(idx));
            navBtns[i] = btn;
            nav.addView(btn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(nav);

        switchTab(0);
        return root;
    }

    private void switchTab(int idx) {
        if (selectedTab != idx && getCurrentFocus() != null) {
            View focus = getCurrentFocus();
            getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(focus.getWindowToken(),0);
            focus.clearFocus();
        }
        selectedTab = idx;
        if (wantsActivity()) {
            onLogUpdated(DnsVpnService.getTimelineSnapshot(), DnsVpnService.getGroupsSnapshot());
        } else if (!allGroups.isEmpty() || !allTimeline.isEmpty()) {
            onLogUpdated(Collections.emptyList(), Collections.emptyList());
        }
        brand.setText(new String[]{"ShieldDNS","DNS providers","Activity","Settings"}[idx]);
        lead(brand, icons[idx], UiTheme.TEXT_PRIMARY);
        tabHome.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        tabDns.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        tabActivity.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        tabSettings.setVisibility(idx == 3 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 4; i++) {
            boolean sel = (i == idx);
            navBtns[i].setSelected(sel);
            navBtns[i].setCompoundDrawables(null,icon(icons[i],sel ? UiTheme.TEXT_PRIMARY : UiTheme.TEXT_SECONDARY,22),null,null);
            navBtns[i].setTextColor(sel ? UiTheme.TEXT_PRIMARY : UiTheme.TEXT_SECONDARY);
            navBtns[i].setBackground(sel ? UiTheme.rounded(this, UiTheme.BG_ELEVATED, 14, 0) : null);
        }
    }

    // ================= TAB 1: SHIELD (CALM, ICONIC HOME) =================

    private TextView privateDnsWarning;

    private View buildHomeTab() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(0,0,0,dp(20));
        shieldOrb = new ShieldOrbView(this);
        shieldOrb.setOnClickListener(v -> onShieldClicked());
        shieldOrb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        LinearLayout.LayoutParams dial=new LinearLayout.LayoutParams(dp(232),dp(232));
        dial.topMargin=dp(4);
        col.addView(shieldOrb,dial);

        statusTitle = label("Protection off",27,UiTheme.TEXT_PRIMARY);
        statusTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        statusTitle.setLetterSpacing(-0.025f);
        statusTitle.setGravity(Gravity.CENTER);
        statusTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        col.addView(statusTitle);
        statusSub = new TextView(this);
        statusSub.setTextSize(14);
        statusSub.setTextColor(UiTheme.TEXT_SECONDARY);
        statusSub.setGravity(Gravity.CENTER);
        statusSub.setPadding(dp(16),dp(5),dp(16),dp(28));
        col.addView(statusSub);
        privateDnsWarning = label("Android Private DNS may bypass local filtering. Check your network settings.",14,UiTheme.TEXT_PRIMARY);
        privateDnsWarning.setVisibility(View.GONE);
        privateDnsWarning.setPadding(dp(16),dp(12),dp(16),dp(12));
        privateDnsWarning.setBackground(UiTheme.rounded(this,UiTheme.BG_ELEVATED,14,UiTheme.BORDER));
        homeCard(col,privateDnsWarning,12);

        LinearLayout card = settingsCard();
        card.setPadding(dp(16),dp(15),dp(16),dp(14));
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        totalQueries = label("0 requests",16,UiTheme.TEXT_PRIMARY);
        heading.addView(totalQueries,new LinearLayout.LayoutParams(0,-2,1));
        TextView details = label("Activity",13,UiTheme.TEXT_PRIMARY);
        details.setCompoundDrawables(null,null,icon(R.drawable.arrow,UiTheme.TEXT_PRIMARY,17),null);
        details.setCompoundDrawablePadding(dp(5));
        heading.addView(details);
        card.addView(heading);
        card.setOnClickListener(v -> viewRequests(0));
        heading.setPadding(0,0,0,dp(16));
        LinearLayout stats = new LinearLayout(this);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        statBlocked = addMetricColumn(stats,"Blocked",UiTheme.TEXT_PRIMARY);
        stats.addView(makeVerticalDivider(),new LinearLayout.LayoutParams(dp(1),dp(32)));
        statAllowed = addMetricColumn(stats,"Allowed",UiTheme.TEXT_PRIMARY);
        stats.addView(makeVerticalDivider(),new LinearLayout.LayoutParams(dp(1),dp(32)));
        statCached = addMetricColumn(stats,"Cached",UiTheme.TEXT_PRIMARY);
        card.addView(stats);
        homeCard(col,card,14);

        LinearLayout info = settingsCard();
        LinearLayout provider = buildKeyValueRow("Provider","",true);
        homeProviderValue = (TextView) provider.getTag();
        lead((TextView)provider.getChildAt(0),R.drawable.dns,UiTheme.TEXT_PRIMARY);
        provider.setOnClickListener(v -> switchTab(1));
        info.addView(provider);
        info.addView(UiTheme.horizontalDivider(this),dividerLp());
        LinearLayout protocol = buildKeyValueRow("Protocol","",true);
        homeProtocolValue = (TextView) protocol.getTag();
        lead((TextView)protocol.getChildAt(0),R.drawable.settings,UiTheme.TEXT_SECONDARY);
        protocol.setOnClickListener(v -> switchTab(3));
        info.addView(protocol);
        homeCard(col,info,0);
        sv.addView(col);
        return sv;
    }

    private void homeCard(LinearLayout col, View child, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(18),0,dp(18),dp(gap));
        col.addView(child,lp);
    }

    private void viewRequests(int filter) {
        switchTab(2);
        setActivityMode(false);
        searchLogs.setText("");
        review.setChecked(false);
        filterChips[filter].performClick();
    }

    private TextView addMetricColumn(LinearLayout parent, String label, int color) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);

        TextView val = new TextView(this);
        val.setText("0");
        val.setMaxLines(1);
        val.setAutoSizeTextTypeUniformWithConfiguration(12,22,1,TypedValue.COMPLEX_UNIT_SP);
        int filter = 1+parent.getChildCount()/2;
        col.setOnClickListener(v -> viewRequests(filter));
        val.setTextColor(color);

        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setGravity(Gravity.CENTER);
        col.addView(val, new LinearLayout.LayoutParams(-1,dp(32)));

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(UiTheme.TEXT_SECONDARY);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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
        val.setMaxWidth(getResources().getDisplayMetrics().widthPixels/2);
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
        heading.setText("Choose a resolver");
        heading.setTextColor(UiTheme.TEXT_PRIMARY);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        topBar.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnSpeedTest = UiTheme.button(this, "Test UDP", UiTheme.BG_ROOT, UiTheme.TEXT_PRIMARY, UiTheme.TEXT_PRIMARY);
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
            ping.setTextColor(UiTheme.TEXT_SECONDARY);
            ping.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            ping.setTypeface(Typeface.DEFAULT_BOLD);
            ping.setPadding(0, 0, dp(8), 0);
            presetPings.add(ping);
            top.addView(ping);

            top.addView(UiTheme.badge(this, p.tag, UiTheme.TEXT_SECONDARY));

            TextView check = new TextView(this);
            check.setText("  ✓");
            check.setTextColor(UiTheme.TEXT_PRIMARY);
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
        TextView tip = new TextView(this);
        tip.setText("Enter an HTTPS endpoint for encrypted DNS, or an IPv4 address for plain UDP. Add both to switch protocols in Settings.");
        tip.setTextColor(UiTheme.TEXT_SECONDARY);
        tip.setTextSize(13);
        tip.setPadding(0,dp(6),0,0);
        customCard.addView(tip);

        inputCustomIp = UiTheme.input(this, "IPv4 address (e.g. 45.90.28.0)", cfg.customIp);
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ipLp.topMargin = dp(10);
        customCard.addView(inputCustomIp, ipLp);

        inputCustomDoh = UiTheme.input(this, "https://dns.example.com/dns-query", cfg.customDoh);
        LinearLayout.LayoutParams dohLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dohLp.topMargin = dp(8);
        customCard.addView(inputCustomDoh, dohLp);

        TextView btnSaveCustom = UiTheme.button(this, "Use Custom DNS", UiTheme.BG_ROOT, UiTheme.TEXT_PRIMARY, UiTheme.TEXT_PRIMARY);
        btnSaveCustom.setOnClickListener(v -> {
            String ip = inputCustomIp.getText().toString().trim();
            String doh = inputCustomDoh.getText().toString().trim();
            if (!ip.isEmpty() && !InputChecks.ipv4(ip)) {
                inputCustomIp.setError("Use a valid IPv4 address");
                return;
            }
            if (!doh.isEmpty() && !InputChecks.https(doh)) {
                inputCustomDoh.setError("Use a valid https:// endpoint");
                return;
            }
            if (ip.isEmpty() && doh.isEmpty()) {
                Toast.makeText(this, "Enter an IPv4 address or https:// URL", Toast.LENGTH_SHORT).show();
                return;
            }
            cfg.useDoh = !doh.isEmpty();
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
                btnSpeedTest.setText("Test UDP");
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

        btnModeApps = makeSegmentBtn("Groups", v -> setActivityMode(true));
        btnModeRecent = makeSegmentBtn("Recent", v -> setActivityMode(false));
        seg.addView(btnModeApps, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        seg.addView(btnModeRecent, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(seg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnAddRule = UiTheme.button(this, "+ Rule", UiTheme.TEXT_PRIMARY, UiTheme.BG_CARD, UiTheme.BORDER);
        btnAddRule.setPadding(dp(12), dp(9), dp(12), dp(9));
        btnAddRule.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btnAddRule.setOnClickListener(v -> showAddRuleModal());
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.leftMargin = dp(8);
        topRow.addView(btnAddRule, arLp);
        col.addView(topRow);
        searchLogs = UiTheme.input(this,"Search domains or apps","");
        lead(searchLogs, R.drawable.search,UiTheme.TEXT_SECONDARY);
        searchLogs.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        searchLogs.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void afterTextChanged(Editable s) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                searchTerm = s.toString().trim().toLowerCase(Locale.ROOT);
                applyLogFilter();
            }
        });
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(-1,-2);
        searchLp.topMargin = dp(12);
        col.addView(searchLogs,searchLp);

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
            chip.setPadding(dp(10),dp(9),dp(10),dp(9));
            chip.setMinHeight(dp(40));
            chip.setGravity(Gravity.CENTER);
            chip.setTextColor(i == 0 ? UiTheme.BG_ROOT : UiTheme.TEXT_SECONDARY);
            chip.setBackground(UiTheme.rounded(this, i == 0 ? UiTheme.TEXT_PRIMARY : UiTheme.BG_CARD, 14,
                    i == 0 ? UiTheme.TEXT_PRIMARY : UiTheme.BORDER));
            chip.setOnClickListener(v -> {
                logFilter = fIdx;
                if (fIdx==1) review.setChecked(false);
                for (int j = 0; j < 4; j++) {
                    boolean active = (j == fIdx);
                    filterChips[j].setTextColor(active ? UiTheme.BG_ROOT : UiTheme.TEXT_SECONDARY);
                    filterChips[j].setBackground(UiTheme.rounded(this, active ? UiTheme.TEXT_PRIMARY : UiTheme.BG_CARD, 14,
                            active ? UiTheme.TEXT_PRIMARY : UiTheme.BORDER));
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
        btnClear.setMinHeight(dp(44));
        btnClear.setGravity(Gravity.CENTER);
        btnClear.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle("Clear activity?")
                .setMessage("This clears all request history, counters and cached DNS answers. Your rules stay in place.")
                .setPositiveButton("Clear", (d,i) -> DnsVpnService.clearLogsAndStats())
                .setNegativeButton("Cancel",null).show());
        filterRow.addView(btnClear);
        android.widget.HorizontalScrollView chips = new android.widget.HorizontalScrollView(this);
        chips.setFillViewport(true);
        chips.setHorizontalScrollBarEnabled(false);
        chips.addView(filterRow);
        col.addView(chips,frLp);

        review=new Switch(this);
        review.setText("Unblocked ads & trackers only");
        review.setTextColor(UiTheme.TEXT_PRIMARY);
        review.setTextSize(14);
        review.setMinHeight(dp(48));
        review.setPadding(dp(4),0,dp(4),dp(6));
        review.setOnCheckedChangeListener((b,on) -> {
            if (on && logFilter==1) filterChips[0].performClick();
            else applyLogFilter();
        });
        col.addView(review);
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
        activityEmptyState.setCompoundDrawables(null,icon(R.drawable.activity,UiTheme.TEXT_PRIMARY,42),null,null);
        activityEmptyState.setCompoundDrawablePadding(dp(14));
        listWrap.addView(activityEmptyState,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));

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
        tv.setMinHeight(dp(44));
        tv.setOnClickListener(click);
        return tv;
    }

    private void setActivityMode(boolean appsMode) {
        appViewMode = appsMode;
        btnModeApps.setTextColor(appsMode ? UiTheme.BG_ROOT : UiTheme.TEXT_SECONDARY);
        btnModeApps.setBackground(appsMode ? UiTheme.rounded(this, UiTheme.TEXT_PRIMARY, 9, UiTheme.TEXT_PRIMARY) : null);
        btnModeRecent.setTextColor(!appsMode ? UiTheme.BG_ROOT : UiTheme.TEXT_SECONDARY);
        btnModeRecent.setBackground(!appsMode ? UiTheme.rounded(this, UiTheme.TEXT_PRIMARY, 9, UiTheme.TEXT_PRIMARY) : null);
        activityListView.setAdapter(appsMode ? groupAdapter : timelineAdapter);
        applyLogFilter();
    }

    // ================= TAB 4: SETTINGS =================

    private TextView listCount,listStatus,listInfo,updateLists;
    private final Runnable refreshFilters=() -> {
        FilterData data=DomainCatalog.extra;
        boolean running=FilterUpdates.updating.get();
        android.content.SharedPreferences prefs=FilterUpdates.prefs(this);
        long time=prefs.getLong("last",0);
        long checked=prefs.getLong("checked",time);
        java.text.DateFormat date=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT);
        String info=time==0 ? "Bundled lists · Dec 17, 2026" : "Updated "+date.format(new java.util.Date(time));
        if (checked>time) info+="\nChecked "+date.format(new java.util.Date(checked));
        if (data.size()==0) info="Loading offline lists…";
        if (prefs.getBoolean("failed",false)) info="Update failed. Previous rules remain active.\n"+info;
        if (FilterUpdates.automatic(this)) info+="\nDaily on unmetered Wi-Fi when battery is sufficient.";
        if (data.size()==0 && FilterUpdates.ready()) info="Using built-in rules only. Tap Update now to retry.";
        listCount.setText(data.size()==0 ? (FilterUpdates.ready() ? "Built-in only" : "Loading…") : String.format(Locale.getDefault(),"%,d rules",data.size()));
        listStatus.setText(String.format(Locale.getDefault(),"%,d ads   /   %,d trackers",data.ads.size(),data.trackers.size()));
        listInfo.setText("EasyList + EasyPrivacy + AdGuard DNS\n"+info);
        updateLists.setEnabled(!running);
        updateLists.setText(running ? "Updating…" : "Update now");
        applyLogFilter();
    };

    private View buildSettingsTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(4), dp(16), dp(24));

        col.addView(sectionHeader("Appearance"));
        LinearLayout modes=new LinearLayout(this);
        modes.setBackground(UiTheme.rounded(this,UiTheme.BG_CARD,16,UiTheme.BORDER));
        modes.setPadding(dp(4),dp(4),dp(4),dp(4));
        for (int i=0;i<UiTheme.MODES.length;i++) {
            int choice=i;
            boolean current=i==UiTheme.mode(this);
            TextView option=makeSegmentBtn(UiTheme.MODES[i], v -> {
                if (current) return;
                getSharedPreferences("appearance",0).edit().putInt("mode",choice).apply();
                recreate();
            });
            option.setSelected(current);
            option.setTextSize(14);
            option.setTextColor(current?UiTheme.BG_ROOT:UiTheme.TEXT_SECONDARY);
            if (current) option.setBackground(UiTheme.rounded(this,UiTheme.TEXT_PRIMARY,12,0));
            modes.addView(option,new LinearLayout.LayoutParams(0,-2,1));
        }
        col.addView(modes);

        // Section 1: Connection
        col.addView(sectionHeader("Connection"));
        LinearLayout connCard = settingsCard();
        addSettingSwitch(connCard, "Encrypted DNS (DoH)", cfg.useDoh, v -> { cfg.useDoh = v; persistConfig(false); });
        encryptedSwitch = (Switch) connCard.getChildAt(0);
        TextView encryptionNote = new TextView(this);
        encryptionNote.setText("Encrypted mode never falls back to plain DNS. For custom DNS, enter both endpoints to enable switching.");
        encryptionNote.setTextColor(UiTheme.TEXT_SECONDARY);
        encryptionNote.setTextSize(13);
        encryptionNote.setPadding(dp(16),0,dp(16),dp(14));
        if ("custom".equals(cfg.presetId)) connCard.addView(encryptionNote);
        connCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(connCard, "DNS Caching", cfg.cacheEnabled, v -> { cfg.cacheEnabled = v; persistConfig(false); });
        connCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(connCard, "Connect on Boot", cfg.autoStartOnBoot, v -> { cfg.autoStartOnBoot = v; persistConfig(false); });
        col.addView(connCard);

        // Section 2: Filtering
        col.addView(sectionHeader("Filtering"));
        LinearLayout filtCard = settingsCard();
        addSettingSwitch(filtCard, "Advertising", cfg.blockAds, v -> { cfg.blockAds = v; persistConfig(false); });
        filtCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(filtCard,"Analytics & trackers",cfg.blockTrackers,v -> { cfg.blockTrackers=v; persistConfig(false); });
        filtCard.addView(UiTheme.horizontalDivider(this),dividerLp());
        addSettingSwitch(filtCard, "Social trackers", cfg.blockSocial, v -> { cfg.blockSocial = v; persistConfig(false); });
        filtCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        addSettingSwitch(filtCard, "Device Telemetry", cfg.blockOem, v -> { cfg.blockOem = v; persistConfig(false); });
        filtCard.addView(UiTheme.horizontalDivider(this),dividerLp());
        addSettingSwitch(filtCard, "Prime X-Ray hosts (beta)", cfg.blockXray, v -> { cfg.blockXray = v; persistConfig(false); });
        filtCard.addView(UiTheme.horizontalDivider(this),dividerLp());
        LinearLayout row=buildKeyValueRow("Blocklists","",true);
        listCount=(TextView)row.getTag();
        filtCard.addView(row);
        col.addView(filtCard);
        LinearLayout lists=settingsCard();
        addSettingSwitch(lists,"Automatic updates",FilterUpdates.automatic(this), enabled -> {
            FilterUpdates.prefs(this).edit().putBoolean("automatic",enabled).apply();
            FilterUpdates.schedule(this);
            refreshFilters.run();
        });
        lists.addView(UiTheme.horizontalDivider(this),dividerLp());
        listStatus=label("",15,UiTheme.TEXT_PRIMARY);
        listStatus.setPadding(dp(16),dp(12),dp(16),dp(5));
        lists.addView(listStatus);
        listInfo=new TextView(this);
        listInfo.setTextSize(13);
        listInfo.setLineSpacing(dp(2),1);
        listInfo.setTextColor(UiTheme.TEXT_SECONDARY);
        listInfo.setPadding(dp(16),0,dp(16),dp(12));
        lists.addView(listInfo);
        updateLists=UiTheme.button(this,"Update now",UiTheme.TEXT_PRIMARY,UiTheme.BG_ELEVATED,0);
        updateLists.setOnClickListener(v -> FilterUpdates.refresh(this,() -> {},
                new java.util.concurrent.atomic.AtomicBoolean()));
        homeCard(lists,updateLists,0);
        LinearLayout about=buildKeyValueRow("Sources & licensing","",true);
        about.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle("EasyList, EasyPrivacy & AdGuard DNS")
                .setMessage("Adapted from EasyList and EasyPrivacy (https://easylist.to/, CC BY-SA 3.0) and AdGuard DNS filter (https://github.com/AdguardTeam/AdguardSDNSFilter, GPL-3.0). Only unconditional whole-domain rules are imported. Shared services stay protected, and narrow subdomain allow rules never disable parent ad networks.\n\nUpdates download directly from easylist.to and adguardteam.github.io. ShieldDNS never sends activity or custom rules to list providers.")
                .setPositiveButton("Done",null).show());
        lists.addView(about);
        row.setOnClickListener(v -> {
            boolean expand=lists.getVisibility()!=View.VISIBLE;
            lists.setVisibility(expand ? View.VISIBLE : View.GONE);
            ((TextView)row.getChildAt(2)).setText(expand?"  −":"  ›");
            if (expand) sv.post(() -> sv.smoothScrollTo(0,Math.max(0,row.getTop()+filtCard.getTop()-dp(16))));
        });
        lists.setVisibility(View.GONE);
        LinearLayout.LayoutParams listLp=new LinearLayout.LayoutParams(-1,-2);
        listLp.topMargin=dp(8);
        col.addView(lists,listLp);

        // Section 3: App Bypass & Privacy
        col.addView(sectionHeader("General"));
        LinearLayout genCard = settingsCard();
        addSettingSwitch(genCard, "Keep activity in memory", cfg.showActivity, enabled -> {
            cfg.showActivity=enabled;
            persistConfig(false);
            if (!enabled) {
                DnsVpnService.forgetActivity();
                onLogUpdated(Collections.emptyList(),Collections.emptyList());
            }
            applyLogFilter();
        });
        genCard.addView(UiTheme.horizontalDivider(this), dividerLp());
        LinearLayout bypassRow = buildKeyValueRow("App Bypass", cfg.bypassedApps.size() + " apps", true);
        bypassSummaryValue = (TextView) bypassRow.getTag();
        bypassRow.setOnClickListener(v -> {
            v.setEnabled(false);
            loadInstalledAppsAsync(v);
        });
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
        sw.setOnCheckedChangeListener((b, checked) -> {
            if (b != encryptedSwitch || cfg.useDoh != checked) onChange.accept(checked);
        });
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
        body.setText("Android will ask to create a local VPN. ShieldDNS checks DNS requests on this device and sends allowed lookups to your DNS provider.\n\n"
                + "• Other traffic stays direct. This replaces any active VPN.\n"
                + "• Optional activity history stays in memory. Apps using their own DNS may bypass filtering.");
        body.setTextColor(UiTheme.TEXT_SECONDARY);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(0, 0, 0, dp(18));
        card.addView(body);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(card);
        Dialog dlg = UiTheme.modal(this, scroll);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);

        TextView btnClose = UiTheme.button(this, "Close", UiTheme.TEXT_SECONDARY, UiTheme.BG_ELEVATED, UiTheme.BORDER);
        btnClose.setOnClickListener(v -> dlg.dismiss());
        row.addView(btnClose);

        if (startOnContinue) {
            TextView btnOk = UiTheme.button(this, "Continue", UiTheme.BG_ROOT, UiTheme.TEXT_PRIMARY, UiTheme.TEXT_PRIMARY);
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

    private void showRules() {
        BlocklistManager manager = getActiveBlocklist();
        Set<String> blocked = manager.getUserBlocked();
        Set<String> allowed = manager.getUserAllowed();
        List<String> domains = new ArrayList<>(blocked);
        domains.addAll(allowed);
        Collections.sort(domains);
        LinearLayout card = settingsCard();
        card.setPadding(dp(18),dp(20),dp(18),dp(18));
        card.addView(label("Domain rules",20,UiTheme.TEXT_PRIMARY));
        TextView tip = new TextView(this);
        tip.setText((domains.isEmpty() ? "No custom rules yet. " : "Tap a domain to change or reset it. ")
                + "Rules include subdomains. The most specific rule wins. Your provider may still block allowed domains.");
        tip.setTextSize(14);
        tip.setTextColor(UiTheme.TEXT_SECONDARY);
        tip.setPadding(0,dp(8),0,dp(16));
        card.addView(tip);
        Dialog dialog = UiTheme.modal(this,card);
        if (!domains.isEmpty()) {
            ListView list = new ListView(this);
            list.setDividerHeight(0);
            list.setAdapter(new BaseAdapter() {
                public int getCount() { return domains.size(); }
                public Object getItem(int i) { return domains.get(i); }
                public long getItemId(int i) { return i; }
                public View getView(int i, View recycled, ViewGroup parent) {
                    String domain = domains.get(i);
                    boolean deny = blocked.contains(domain);
                    LinearLayout row = buildKeyValueRow(domain,deny ? "Block" : "Allow",true);
                    row.setPadding(0,dp(12),0,dp(12));
                    ((TextView)row.getTag()).setTextColor(deny ? UiTheme.TEXT_PRIMARY : UiTheme.TEXT_PRIMARY);
                    return row;
                }
            });
            list.setOnItemClickListener((a,v,i,id) -> {
                dialog.dismiss();
                showDomainRuleModal(domains.get(i));
            });
            int height = Math.min(dp(58)*domains.size(),getResources().getDisplayMetrics().heightPixels/3);
            card.addView(list,new LinearLayout.LayoutParams(-1,height));
        }
        TextView add = UiTheme.button(this,"Check or add domain",UiTheme.BG_ROOT,UiTheme.TEXT_PRIMARY,0);
        add.setOnClickListener(v -> { dialog.dismiss(); showAddRuleModal(); });
        addModalStackBtn(card,add,dp(8));
        TextView done = UiTheme.button(this,"Done",UiTheme.TEXT_PRIMARY,UiTheme.BG_ELEVATED,0);
        done.setOnClickListener(v -> dialog.dismiss());
        addModalStackBtn(card,done,0);
        dialog.show();
    }

    private void showAddRuleModal() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_MODAL, 18, UiTheme.BORDER_MODAL));
        card.setPadding(dp(20), dp(20), dp(20), dp(18));

        TextView title = new TextView(this);
        title.setText("Check or add a domain");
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
        TextView warning=inlineWarning(card);

        ScrollView body=new ScrollView(this);
        body.addView(card);
        Dialog dlg = UiTheme.modal(this, body);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView btnBlock = UiTheme.button(this, "Block", UiTheme.BG_ROOT, UiTheme.TEXT_PRIMARY, UiTheme.TEXT_PRIMARY);
        btnBlock.setOnClickListener(v -> {
            String d = InputChecks.domain(input.getText().toString());
            if (d.isEmpty()) { input.setError("Enter a domain such as example.com"); return; }
            requestBlock(d,dlg,warning,btnBlock);
        });
        TextView btnAllow = UiTheme.button(this, "Allow", UiTheme.TEXT_PRIMARY, UiTheme.BG_ELEVATED, UiTheme.BORDER);
        btnAllow.setOnClickListener(v -> {
            String d = InputChecks.domain(input.getText().toString());
            if (d.isEmpty()) { input.setError("Enter a domain such as example.com"); return; }
            getActiveBlocklist().addAllowedDomain(d);
            dlg.dismiss();
            Toast.makeText(this, "Allowed " + d, Toast.LENGTH_SHORT).show();
        });

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = dp(6);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.leftMargin = dp(6);
        row.addView(btnBlock, lp1);
        row.addView(btnAllow, lp2);
        TextView preview = new TextView(this);
        preview.setTextColor(UiTheme.TEXT_SECONDARY);
        preview.setTextSize(14);
        preview.setPadding(0,0,0,dp(16));
        preview.setText("Check local rules without sending a request.");
        card.addView(preview,card.indexOfChild(input)+1);
        BlocklistManager rules = getActiveBlocklist();
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            public void onTextChanged(CharSequence value, int start, int before, int count) {}
            public void afterTextChanged(Editable value) {
                warning.setVisibility(View.GONE);
                btnBlock.setTag(null);
                btnBlock.setText("Block");
                String host = InputChecks.domain(value.toString());
                if (host.isEmpty()) {
                    preview.setText("Enter a hostname to check local rules.");
                    return;
                }
                DomainCatalog.Kind kind = DomainCatalog.classify(host);
                String verdict = rules.isBlocked(host,kind,cfg) ? "Blocked locally" : "Allowed locally";
                preview.setText(verdict + "  ·  " + kind.label + "\n" + host);
            }
        });
        card.addView(row);

        dlg.show();
    }

    private TextView inlineWarning(LinearLayout card) {
        TextView warning=new TextView(this);
        warning.setTextSize(14);
        warning.setTextColor(UiTheme.TEXT_PRIMARY);
        warning.setPadding(dp(14),dp(12),dp(14),dp(12));
        warning.setBackground(UiTheme.rounded(this,UiTheme.BG_ELEVATED,12,UiTheme.BORDER_MODAL));
        warning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
        warning.setVisibility(View.GONE);
        addModalStackBtn(card,warning,dp(12));
        return warning;
    }

    private void requestBlock(String domain,Dialog owner,TextView warning,TextView action) {
        if (!DomainCatalog.classify(domain).isFilter() && !domain.equals(action.getTag())) {
            warning.setText(DomainCatalog.warning(domain)+"\n\nThis applies to "+domain+" and its subdomains in all filtered apps.");
            warning.setVisibility(View.VISIBLE);
            action.setText("Block anyway");
            action.setTag(domain);
            return;
        }
        getActiveBlocklist().addBlockedDomain(domain);
        owner.dismiss();
        Toast.makeText(this,"Blocked "+domain,Toast.LENGTH_SHORT).show();
    }

    private TextView categoryLabel(DomainCatalog.Kind kind) {
        int color=UiTheme.TEXT_SECONDARY;
        TextView text=label(kind.label,12,color);
        text.setPadding(0,dp(3),0,dp(2));
        return text;
    }

    private void showDomainRuleModal(String domain) {
        if (domain == null || domain.isEmpty() || domain.startsWith("(")) return;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiTheme.rounded(this, UiTheme.BG_MODAL, 18, UiTheme.BORDER_MODAL));
        card.setPadding(dp(20), dp(20), dp(20), dp(18));

        TextView title = new TextView(this);
        title.setText(domain);
        title.setTextColor(UiTheme.TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, 0, 0, dp(14));
        card.addView(title);

        ScrollView body=new ScrollView(this);
        body.addView(card);
        Dialog dlg = UiTheme.modal(this, body);

        DomainCatalog.Kind kind=DomainCatalog.classify(domain);
        card.addView(categoryLabel(kind));
        BlocklistManager manager=getActiveBlocklist();
        Boolean custom=DomainRules.lookup(domain,manager.getUserAllowed(),manager.getUserBlocked());
        String decision=custom!=null ? (custom ? "Blocked by your rule." : "Allowed by your rule.")
                : manager.isBlocked(domain,kind,cfg) ? "Blocked by local filters."
                : kind.isFilter() ? "This filter is switched off." : "No local block.";
        TextView reason=new TextView(this);
        reason.setText((kind.isFilter() ? kind.detail : DomainCatalog.warning(domain))+" "+decision);
        reason.setTextColor(UiTheme.TEXT_SECONDARY);
        reason.setTextSize(13);
        reason.setPadding(0,0,0,dp(14));
        card.addView(reason);
        TextView warning=inlineWarning(card);
        TextView btnBlock = UiTheme.button(this, "Block Domain", UiTheme.BG_ROOT, UiTheme.TEXT_PRIMARY, UiTheme.TEXT_PRIMARY);
        btnBlock.setOnClickListener(v -> {
            requestBlock(domain,dlg,warning,btnBlock);
            if (warning.getVisibility()==View.VISIBLE) reason.setText(decision);
        });
        addModalStackBtn(card, btnBlock, dp(8));

        TextView btnAllow = UiTheme.button(this, "Allow Domain", UiTheme.TEXT_PRIMARY, UiTheme.BG_ELEVATED, UiTheme.BORDER);
        btnAllow.setOnClickListener(v -> {
            getActiveBlocklist().addAllowedDomain(domain);
            dlg.dismiss();
            Toast.makeText(this, "Allowed " + domain, Toast.LENGTH_SHORT).show();
        });
        addModalStackBtn(card, btnAllow, dp(8));

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnReset = UiTheme.button(this, "Reset", UiTheme.TEXT_SECONDARY, UiTheme.BG_ELEVATED, UiTheme.BORDER);
        boolean exact=manager.getUserAllowed().contains(domain) || manager.getUserBlocked().contains(domain);
        btnReset.setEnabled(exact);
        btnReset.setAlpha(exact ? 1f : 0.45f);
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
        if (review.isChecked()) summary.setText("Ad and tracker matches • last result per domain");
        summary.setTextColor(UiTheme.TEXT_SECONDARY);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        summary.setPadding(0, dp(3), 0, dp(12));
        card.addView(summary);

        Dialog dlg = UiTheme.modal(this, card);

        ScrollView sv = new ScrollView(this);
        LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);

        for (DnsVpnService.DomainStat ds : visibleDomains(group)) {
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
            left.addView(categoryLabel(ds.category));

            TextView meta = new TextView(this);
            meta.setText(ds.hits + (ds.hits == 1 ? " request" : " requests") + " • " + ds.lastTime);
            meta.setTextColor(UiTheme.TEXT_SECONDARY);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            left.addView(meta);
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            int c = (ds.lastResultType == DnsVpnService.RESULT_BLOCKED) ? UiTheme.TEXT_PRIMARY
                    : (ds.lastResultType == DnsVpnService.RESULT_CACHED ? UiTheme.TEXT_SECONDARY : UiTheme.TEXT_PRIMARY);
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
        TextView btnDone = UiTheme.button(this, "Done", UiTheme.BG_ROOT, UiTheme.TEXT_PRIMARY, UiTheme.TEXT_PRIMARY);
        btnDone.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(12);
        card.addView(btnDone, dLp);

        dlg.show();
    }

    private void addModalStackBtn(LinearLayout parent, View btn, int bottomMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = bottomMarginPx;
        parent.addView(btn, lp);
    }

    // ================= DATA & STATE UPDATES =================

    private void loadInstalledAppsAsync(View trigger) {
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
                if (isFinishing() || isDestroyed()) return;
                trigger.setEnabled(true);
                installedApps.clear();
                installedApps.addAll(list);
                if (selectedTab == 3 && hasWindowFocus()) showAppBypassModal();
            });
        }, "ShieldDNS-Apps").start();
    }

    private boolean matches(String domain,String group,int result, DomainCatalog.Kind kind) {
        if (logFilter==1 && result!=DnsVpnService.RESULT_BLOCKED) return false;
        if (logFilter==2 && result!=DnsVpnService.RESULT_ALLOWED) return false;
        if (logFilter==3 && result!=DnsVpnService.RESULT_CACHED) return false;
        if (review.isChecked() && (result==DnsVpnService.RESULT_BLOCKED
                || !kind.isFilter())) return false;
        return searchTerm.isEmpty() || domain.toLowerCase(Locale.ROOT).contains(searchTerm)
                || group.toLowerCase(Locale.ROOT).contains(searchTerm);
    }

    private List<DnsVpnService.DomainStat> visibleDomains(DnsVpnService.GroupSummary group) {
        List<DnsVpnService.DomainStat> rows=group.sortedDomains();
        rows.removeIf(ds -> !matches(ds.domain,group.groupName,ds.lastResultType,ds.category));
        return rows;
    }

    private void applyLogFilter() {
        filteredTimeline.clear();
        for (DnsVpnService.QueryLogEntry e : allTimeline) {
            if (matches(e.domain,e.groupName,e.resultType,e.category)) filteredTimeline.add(e);
        }
        filteredGroups.clear();
        for (DnsVpnService.GroupSummary g:allGroups) {
            for (DnsVpnService.DomainStat ds:g.domains.values()) {
                if (matches(ds.domain,g.groupName,ds.lastResultType,ds.category)) {
                    filteredGroups.add(g);
                    break;
                }
            }
        }

        if (groupAdapter != null) groupAdapter.notifyDataSetChanged();
        if (timelineAdapter != null) timelineAdapter.notifyDataSetChanged();
        if (activityEmptyState != null) {
            boolean empty = appViewMode ? filteredGroups.isEmpty() : filteredTimeline.isEmpty();
            activityEmptyState.setText(!cfg.showActivity ? "Activity is off. Enable it in Settings to see domains."
                    : review.isChecked() ? "No unblocked ad or tracker matches in this view."
                    : !searchTerm.isEmpty() || logFilter!=0 ? "No matching requests"
                    : DnsVpnService.isRunning() ? "Waiting for the first DNS request"
                    : "Turn on protection to see DNS activity.");
            activityEmptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        }
    }

    private BlocklistManager getActiveBlocklist() {
        DnsVpnService s = DnsVpnService.getInstance();
        return (s != null && s.getBlocklistManager() != null) ? s.getBlocklistManager() : new BlocklistManager(this);
    }

    private void refreshProviderViews() {
        String name = "custom".equals(cfg.presetId)
                ? "Custom DNS" : DnsPreset.findById(cfg.presetId).name;
        if (homeProviderValue != null) homeProviderValue.setText(name);
        if (homeProtocolValue != null) homeProtocolValue.setText(cfg.useDoh ? "DNS-over-HTTPS" : "UDP");
        if (encryptedSwitch != null) {
            encryptedSwitch.setEnabled(!"custom".equals(cfg.presetId)
                    || (InputChecks.https(cfg.customDoh) && InputChecks.ipv4(cfg.customIp)));
            encryptedSwitch.setChecked(cfg.useDoh);
        }
        if (statusSub != null && DnsVpnService.isRunning()) updateSubtitle();
        if (bypassSummaryValue != null) {
            int n = cfg.bypassedApps.size();
            bypassSummaryValue.setText(n == 0 ? "None" : (n + (n == 1 ? " app" : " apps")));
        }
        for (int i = 0; i < DnsPreset.BUILT_IN.size() && i < presetCards.size(); i++) {
            boolean active = DnsPreset.BUILT_IN.get(i).id.equals(cfg.presetId);
            presetCards.get(i).setBackground(UiTheme.rounded(
                    this, active ? UiTheme.BG_ELEVATED : UiTheme.BG_CARD, 14, active ? UiTheme.TEXT_PRIMARY : UiTheme.BORDER));
            presetCheckmarks.get(i).setVisibility(active ? View.VISIBLE : View.GONE);
        }
        if (customDnsCard != null) {
            boolean customActive = "custom".equals(cfg.presetId);
            customDnsCard.setBackground(UiTheme.rounded(
                    this, customActive ? UiTheme.BG_ELEVATED : UiTheme.BG_CARD, 14, customActive ? UiTheme.TEXT_PRIMARY : UiTheme.BORDER));
        }
    }

    @Override
    public void onVpnStateChanged(boolean running) {
        shieldOrb.setProtected(running);
        statusTitle.setText(running ? "Protection on" : "Protection off");
        statusTitle.setTextColor(UiTheme.TEXT_PRIMARY);
        if (running) updateSubtitle();
        else {
            statusSub.setTextColor(UiTheme.TEXT_SECONDARY);
            statusSub.setText("Tap the power button to start");
        }
        shieldOrb.setContentDescription(running ? "Turn off protection" : "Turn on protection");
        applyLogFilter();
    }

    private void updateSubtitle() {
        boolean error = DnsVpnService.hasProviderError();
        statusTitle.setText(error ? "DNS unavailable" : "Protection on");
        statusTitle.setTextColor(UiTheme.TEXT_PRIMARY);
        shieldOrb.setProtected(true);
        statusSub.setTextColor(UiTheme.TEXT_SECONDARY);
        if (error) {
            statusSub.setText("Check your connection or try another provider.");
            return;
        }
        statusSub.setText(cfg.useDoh ? "Encrypted DNS  ·  Tap the shield to stop" : "Plain DNS  ·  Tap the shield to stop");
    }

    @Override
    public void onStatsUpdated(long blocked, long allowed, long cacheHits) {
        if (DnsVpnService.isRunning()) updateSubtitle();
        long total = blocked+allowed+cacheHits;
        totalQueries.setText(java.text.NumberFormat.getIntegerInstance().format(total)
                + (total==1 ? " request" : " requests"));

        statBlocked.setText(String.valueOf(blocked));
        statAllowed.setText(String.valueOf(allowed));
        statCached.setText(String.valueOf(cacheHits));
    }

    @Override public boolean wantsActivity() {
        return selectedTab == 2 && cfg.showActivity;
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

                h.blockedBadge = UiTheme.badge(MainActivity.this, "", UiTheme.TEXT_PRIMARY);
                LinearLayout.LayoutParams blLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blLp.leftMargin = dp(8);
                top.addView(h.blockedBadge, blLp);

                h.okBadge = UiTheme.badge(MainActivity.this, "", UiTheme.TEXT_PRIMARY);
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
            h.okBadge.setVisibility(g.allowedCount + g.cachedCount > 0 ? View.VISIBLE : View.GONE);
            h.okBadge.setText(logFilter == 3 ? g.cachedCount + " cached" : (g.allowedCount+g.cachedCount) + " ok");

            List<DnsVpnService.DomainStat> sorted = visibleDomains(g);
            if (review.isChecked()) {
                h.blockedBadge.setVisibility(View.GONE);
                h.okBadge.setVisibility(View.VISIBLE);
                h.okBadge.setText(sorted.size()+(sorted.size()==1 ? " match" : " matches"));
            }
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
            TextView dom, meta, pill, category;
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
                h.category=label("",12,UiTheme.TEXT_SECONDARY);
                h.category.setPadding(0,dp(3),0,dp(2));
                left.addView(h.category);

                h.meta = new TextView(MainActivity.this);
                h.meta.setTextColor(UiTheme.TEXT_SECONDARY);
                h.meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                left.addView(h.meta);
                row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                h.pill = UiTheme.badge(MainActivity.this, "", UiTheme.TEXT_PRIMARY);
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
            DomainCatalog.Kind kind=e.category;
            h.category.setText(e.alias == null ? kind.label : "Blocked via " + e.alias);
            h.category.setTextColor(UiTheme.TEXT_SECONDARY);
            h.meta.setText(e.groupName + " • " + e.time + " • " + e.latencyMs + " ms");

            int color = (e.resultType == DnsVpnService.RESULT_BLOCKED) ? UiTheme.TEXT_PRIMARY
                    : (e.resultType == DnsVpnService.RESULT_CACHED ? UiTheme.TEXT_SECONDARY : UiTheme.TEXT_PRIMARY);
            String txt = (e.resultType == DnsVpnService.RESULT_BLOCKED) ? "Blocked"
                    : (e.resultType == DnsVpnService.RESULT_CACHED ? "Cached" : "Allowed");
            h.pill.setText(txt);
            h.pill.setTextColor(color);
            h.pill.setBackground(UiTheme.rounded(MainActivity.this, (color & 0xffffff) | 0x19000000, 8, 0));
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
                    bypassed ? UiTheme.BG_ELEVATED : UiTheme.BG_CARD, 10, bypassed ? UiTheme.TEXT_PRIMARY : UiTheme.BORDER));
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
