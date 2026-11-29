package com.freeproxy.hub;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

/** One screen: status and statistics on top, then the automatic, manual or chain page. */
public class MainActivity extends Activity {

    private static final String SESSION = "Free Proxy Hub";
    private static final String MV2_URL = "https://github.com/vincentng295/Magic_V2Ray/releases";
    private static final long STALE_MS = 5 * 60_000L;
    /** For the session only: DNS over HTTPS through the proxy, and no QUIC (free proxies carry TCP reliably, not UDP). */
    private static final String OVERRIDES = "{\"traffic\":{\"hijackDns\":true,\"dnsViaProxy\":true,"
            + "\"foreignDns\":\"https://1.1.1.1/dns-query\"},"
            + "\"routing\":{\"mode\":\"prepend\",\"rules\":[{\"network\":\"udp\",\"port\":\"443\","
            + "\"outboundTag\":\"block\",\"remarks\":\"Block QUIC\"}]}}";

    private static final int PAGE_AUTO = 0, PAGE_MANUAL = 1, PAGE_CHAIN = 2;
    private static final String[] AUTO_PROTOCOLS = {"", "http", "socks5"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ProxySelector.Filter filter = new ProxySelector.Filter();
    private ProxySelector.Sort sort = ProxySelector.Sort.BEST;

    private SharedPreferences prefs;
    private ProxyRepository.Snapshot data;
    private boolean loading;
    private String loadError = "";
    private MagicV2Ray.Info magic;
    private BroadcastReceiver receiver;

    private TextView statUpdated, statOnline, statCountries, status, disconnectButton, refreshButton;
    private TextView autoTab, manualTab, chainTab, autoSummary, autoButton, manualCount, manualButton;
    private final TextView[] protocolChips = new TextView[AUTO_PROTOCOLS.length];
    private View autoPage, manualPage;
    private CountryPicker autoCountry, manualCountry;
    private CheckBox optimise;
    private ProxyAdapter adapter;
    private ChainPage chain;
    private int page;

    private String autoProtocol;
    private Proxy chosen;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        autoProtocol = prefs.getString("protocol", "");

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(dp(10), dp(8), dp(10), dp(8));
        // keeps the search box from grabbing focus (and opening the keyboard) at start
        root.setFocusableInTouchMode(true);

        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, "Free Proxy Hub", 20, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        refreshButton = Ui.button(this, getString(R.string.refresh), Ui.CARD, this::refresh);
        header.addView(refreshButton);
        root.addView(header, Ui.wide(this));

        LinearLayout stats = Ui.row(this);
        statUpdated = stat(stats);
        statOnline = stat(stats);
        statCountries = stat(stats);
        root.addView(stats);

        LinearLayout statusRow = Ui.row(this);
        status = Ui.text(this, "", 13, Ui.MUTED, false);
        statusRow.addView(status, Ui.cell(this));
        disconnectButton = Ui.button(this, getString(R.string.disconnect), Ui.RED, this::disconnect);
        disconnectButton.setVisibility(View.GONE);
        statusRow.addView(disconnectButton);
        root.addView(statusRow);

        LinearLayout tabs = Ui.row(this);
        autoTab = Ui.button(this, getString(R.string.tab_auto), Ui.CARD, () -> showPage(PAGE_AUTO));
        manualTab = Ui.button(this, getString(R.string.tab_manual), Ui.CARD, () -> showPage(PAGE_MANUAL));
        chainTab = Ui.button(this, getString(R.string.tab_chain), Ui.CARD, () -> showPage(PAGE_CHAIN));
        tabs.addView(autoTab, Ui.cell(this));
        tabs.addView(manualTab, Ui.cell(this));
        tabs.addView(chainTab, Ui.cell(this));
        root.addView(tabs);

        autoPage = buildAutoPage();
        manualPage = buildManualPage();
        chain = new ChainPage(this, prefs, new ChainPage.Host() {
            @Override
            public List<Proxy> proxies() {
                return data == null ? new ArrayList<>() : data.proxies;
            }

            @Override
            public Proxy chosen() {
                return chosen;
            }

            @Override
            public void showManual() {
                showPage(PAGE_MANUAL);
            }

            @Override
            public void sendChain(String uri, String name) {
                send(uri, name, 2, R.string.need_api2, MagicV2Ray.FEATURE_CONNECT_CHAIN,
                        MagicV2Ray.FEATURE_CONNECT_NODEID);
            }
        });
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(autoPage, fill);
        root.addView(manualPage, new LinearLayout.LayoutParams(fill));
        root.addView(chain.view, new LinearLayout.LayoutParams(fill));
        setContentView(root);

        showPage(prefs.getInt("page", PAGE_AUTO));
        render();
        new Thread(() -> {
            ProxyRepository.Snapshot s = ProxyRepository.cached(getApplicationContext());
            ui.post(() -> {
                if (s != null && data == null) apply(s);
                refreshIfStale();
            });
        }).start();
    }

    // ------------------------------------------------------------------ pages

    private View buildAutoPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = Ui.column(this);
        scroll.addView(page);

        page.addView(label(getString(R.string.protocol)));
        LinearLayout chips = Ui.row(this);
        String[] names = {getString(R.string.all), "HTTP", "SOCKS5"};
        for (int i = 0; i < AUTO_PROTOCOLS.length; i++) {
            final String value = AUTO_PROTOCOLS[i];
            protocolChips[i] = Ui.button(this, names[i], Ui.CARD, () -> {
                autoProtocol = value;
                prefs.edit().putString("protocol", value).apply();
                updateAutoCountries();
                renderAuto();
            });
            chips.addView(protocolChips[i], Ui.cell(this));
        }
        page.addView(chips);

        page.addView(label(getString(R.string.country)));
        autoCountry = new CountryPicker(Ui.spinner(this), getString(R.string.auto_all_countries),
                prefs.getString("country", ""), code -> {
            prefs.edit().putString("country", code).apply();
            renderAuto();
        });
        page.addView(autoCountry.view, Ui.wide(this));

        optimise = new CheckBox(this);
        optimise.setText(getString(R.string.optimise));
        optimise.setTextColor(Ui.TEXT);
        optimise.setChecked(prefs.getBoolean("optimise", true));
        optimise.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean("optimise", on).apply());
        page.addView(optimise, Ui.wide(this));

        autoSummary = Ui.text(this, "", 14, Ui.MUTED, false);
        autoSummary.setPadding(dp(14), dp(14), dp(14), dp(14));
        autoSummary.setBackground(Ui.box(this, Ui.CARD, Ui.LINE, 12));
        page.addView(autoSummary, Ui.wide(this));

        autoButton = Ui.button(this, getString(R.string.connect), Ui.ACCENT, this::connectAuto);
        autoButton.setTextSize(18);
        autoButton.setMinHeight(dp(60));
        page.addView(autoButton, Ui.wide(this));

        TextView warning = Ui.text(this, getString(R.string.warning), 12, Ui.AMBER, false);
        warning.setPadding(dp(4), dp(10), dp(4), dp(10));
        page.addView(warning);
        return scroll;
    }

    private View buildManualPage() {
        LinearLayout page = Ui.column(this);
        // filters live in the list header, so they scroll away and leave room for the rows
        LinearLayout filters = Ui.column(this);

        EditText search = new EditText(this);
        search.setHint(getString(R.string.search_hint));
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.MUTED);
        search.setPadding(dp(12), dp(10), dp(12), dp(10));
        search.setBackground(Ui.box(this, Ui.CARD, Ui.LINE, 10));
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filter.query = s.toString();
                renderList();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        // outside the list: a text field in a ListView header loses focus when the rows change
        page.addView(search, Ui.wide(this));

        String[] protocols = {"", "http", "socks5", "socks4"};
        Spinner protocol = choice(new String[]{getString(R.string.any_protocol), "HTTP", "SOCKS5", getString(R.string.socks4_view_only)},
                i -> filter.protocol = protocols[i]);
        manualCountry = new CountryPicker(Ui.spinner(this), getString(R.string.any_country), "", code -> {
            filter.countryCode = code;
            renderList();
        });
        filters.addView(pair(protocol, manualCountry.view));

        String[] levels = {"", "elite", "anonymous", "transparent"};
        Spinner anonymity = choice(new String[]{getString(R.string.any_anonymity), "Elite", "Anonymous", "Transparent"},
                i -> filter.anonymity = levels[i]);
        int[] limits = {0, 500, 1000, 2000, 5000};
        Spinner latency = choice(new String[]{getString(R.string.any_latency), "≤ 500 ms", "≤ 1000 ms", "≤ 2000 ms", "≤ 5000 ms"},
                i -> filter.maxLatency = limits[i]);
        filters.addView(pair(anonymity, latency));

        Spinner order = choice(new String[]{getString(R.string.sort_best), getString(R.string.sort_latency),
                getString(R.string.sort_uptime), getString(R.string.sort_country)},
                i -> sort = ProxySelector.Sort.values()[i]);
        CheckBox https = new CheckBox(this);
        https.setText(getString(R.string.https_only));
        https.setTextColor(Ui.TEXT);
        https.setOnCheckedChangeListener((v, on) -> {
            filter.httpsOnly = on;
            renderList();
        });
        filters.addView(pair(order, https));

        manualCount = Ui.text(this, "", 12, Ui.MUTED, false);
        manualCount.setPadding(dp(4), dp(4), dp(4), dp(4));
        filters.addView(manualCount);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.addHeaderView(filters, null, false);
        adapter = new ProxyAdapter(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((AdapterView<?> parent, View v, int position, long id) -> {
            Object item = parent.getItemAtPosition(position);
            if (!(item instanceof Proxy)) return;
            Proxy p = (Proxy) item;
            if (!p.supported()) {
                toast(getString(R.string.socks4_unsupported));
                return;
            }
            chosen = p;
            adapter.setSelected(p.uri());
            renderManualButton();
            chain.render();
        });
        list.setOnItemLongClickListener((parent, v, position, id) -> {
            Object item = parent.getItemAtPosition(position);
            if (!(item instanceof Proxy)) return false;
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("proxy", ((Proxy) item).uri()));
            toast(getString(R.string.copied));
            return true;
        });
        page.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        manualButton = Ui.button(this, "", Ui.ACCENT, this::connectManual);
        page.addView(manualButton, Ui.wide(this));
        return page;
    }

    // ------------------------------------------------------------------ data

    private void refreshIfStale() {
        if (data == null || System.currentTimeMillis() - data.fetchedAt > STALE_MS) refresh();
    }

    private void refresh() {
        if (loading) return;
        loading = true;
        loadError = "";
        render();
        Context app = getApplicationContext();
        new Thread(() -> {
            ProxyRepository.Snapshot s = null;
            String error = "";
            try {
                s = ProxyRepository.download(app);
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
            }
            final ProxyRepository.Snapshot result = s;
            final String message = error;
            ui.post(() -> {
                loading = false;
                loadError = message;
                if (result != null) apply(result);
                else {
                    toast(getString(R.string.load_failed, message));
                    render();
                }
            });
        }).start();
    }

    private void apply(ProxyRepository.Snapshot s) {
        data = s;
        // keep the manual choice only while it is still in the list
        if (chosen != null) {
            Proxy found = null;
            for (Proxy p : s.proxies) if (p.uri().equals(chosen.uri())) found = p;
            chosen = found;
            adapter.setSelected(found == null ? "" : found.uri());
        }
        updateAutoCountries();
        manualCountry.update(s.proxies);
        chain.update();
        render();
    }

    private void updateAutoCountries() {
        if (data == null) return;
        autoCountry.update(ProxySelector.filter(eligible(), protocolOnly(), ProxySelector.Sort.BEST));
    }

    private List<Proxy> eligible() {
        List<Proxy> out = new ArrayList<>();
        for (Proxy p : data.proxies) if (ProxySelector.autoEligible(p)) out.add(p);
        return out;
    }

    private ProxySelector.Filter protocolOnly() {
        ProxySelector.Filter f = new ProxySelector.Filter();
        f.protocol = autoProtocol;
        return f;
    }

    // ------------------------------------------------------------------ rendering

    private void render() {
        refreshButton.setText(loading ? R.string.loading : R.string.refresh);
        int online = 0;
        Set<String> countries = new HashSet<>();
        if (data != null) {
            for (Proxy p : data.proxies) {
                if (!p.alive) continue;
                online++;
                if (!p.countryCode.isEmpty()) countries.add(p.countryCode);
            }
        }
        CharSequence updated = data == null ? "—" : DateUtils.getRelativeTimeSpanString(
                data.fetchedAt, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE);
        statUpdated.setText(updated + "\n"
                + getString(loadError.isEmpty() ? R.string.stat_updated : R.string.stat_updated_error));
        statOnline.setText(online + "\n" + getString(R.string.stat_online));
        statCountries.setText(countries.size() + "\n" + getString(R.string.stat_countries));
        renderAuto();
        renderList();
        renderStatus();
    }

    private void renderAuto() {
        for (int i = 0; i < AUTO_PROTOCOLS.length; i++) {
            Ui.paint(protocolChips[i], AUTO_PROTOCOLS[i].equals(autoProtocol) ? Ui.ACCENT : Ui.CARD);
        }
        List<Proxy> best = data == null ? new ArrayList<>()
                : ProxySelector.best(data.proxies, autoProtocol, autoCountry.selected());
        if (best.isEmpty()) {
            autoSummary.setText(data == null ? R.string.no_list : R.string.no_match);
        } else {
            double sum = 0;
            for (Proxy p : best) sum += p.latency();
            autoSummary.setText((best.size() == 1
                    ? getString(R.string.one_match)
                    : getString(R.string.group_summary, best.size()))
                    + "\n" + getString(R.string.average_latency, Math.round(sum / best.size()))
                    + "\n" + getString(R.string.auto_note));
        }
        autoButton.setAlpha(best.isEmpty() ? 0.5f : 1f);
    }

    private void renderList() {
        if (adapter == null || manualCount == null) return;
        List<Proxy> shown = data == null ? new ArrayList<>() : ProxySelector.filter(data.proxies, filter, sort);
        adapter.setItems(shown);
        manualCount.setText(getResources().getQuantityString(R.plurals.list_count, shown.size(), shown.size()));
        renderManualButton();
    }

    private void renderManualButton() {
        manualButton.setText(chosen == null ? getString(R.string.choose_in_list)
                : getString(R.string.connect_to, chosen.ip, chosen.port));
        manualButton.setAlpha(chosen == null ? 0.5f : 1f);
    }

    private void renderStatus() {
        boolean ours = magic != null && magic.sessionActive && getPackageName().equals(magic.sessionCaller);
        if (magic == null) status.setText(R.string.status_checking);
        else if (!magic.installed) status.setText(R.string.status_missing);
        else if (ours) status.setText(getString(R.string.status_session, magic.sessionName));
        else if (magic.apiLevel < 1) status.setText(getString(R.string.status_old, magic.versionName));
        else status.setText(getString(!magic.stateKnown ? R.string.status_unknown
                    : magic.connected ? R.string.status_other : R.string.status_idle, magic.versionName));
        status.setTextColor(ours ? Ui.GREEN : Ui.MUTED);
        disconnectButton.setVisibility(ours ? View.VISIBLE : View.GONE);
    }

    private void showPage(int which) {
        page = which;
        View[] pages = {autoPage, manualPage, chain.view};
        TextView[] tabs = {autoTab, manualTab, chainTab};
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == which ? View.VISIBLE : View.GONE);
            Ui.paint(tabs[i], i == which ? Ui.ACCENT : Ui.CARD);
        }
        if (which == PAGE_CHAIN) {
            chain.render();
            chain.loadNodes();
        }
        prefs.edit().putInt("page", which).apply();
    }

    // ------------------------------------------------------------------ connecting

    private void connectAuto() {
        if (data == null) {
            refresh();
            return;
        }
        List<Proxy> best = ProxySelector.best(data.proxies, autoProtocol, autoCountry.selected());
        if (best.isEmpty()) {
            toast(getString(R.string.no_suitable));
            return;
        }
        String country = autoCountry.selected().isEmpty() ? getString(R.string.auto) : autoCountry.selected();
        if (best.size() == 1) send(best.get(0).uri(), SESSION + " · " + country, 0, 0);
        else send(ProxySelector.policyGroup(best), SESSION + " · " + country, 3, R.string.need_api3,
                MagicV2Ray.FEATURE_CONNECT_POLICYGROUP);
    }

    private void connectManual() {
        if (chosen == null) {
            toast(getString(R.string.choose_first));
            return;
        }
        send(chosen.uri(), SESSION + " · " + chosen.ip, 0, 0);
    }

    /**
     * Checks the installed Magic V2Ray off the main thread, then sends the request.
     * @param level    API level the uri needs (0 = a plain node link), with {@code missing} shown when it is not met
     * @param features names that must be listed by Magic V2Ray
     */
    private void send(String uri, String name, int level, int missing, String... features) {
        if (!MagicV2Ray.available(this)) {
            toast(getString(R.string.need_mv2));
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(MV2_URL)));
            } catch (ActivityNotFoundException e) {
                toast(MV2_URL);
            }
            return;
        }
        boolean tune = optimise.isChecked();
        Context app = getApplicationContext();
        new Thread(() -> {
            MagicV2Ray.Info info = MagicV2Ray.info(app);
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                magic = info;
                renderStatus();
                boolean supported = info.apiLevel >= level;
                for (String f : features) supported &= info.has(f);
                if (!supported) {
                    toast(getString(missing));
                    return;
                }
                if (MagicV2Ray.connect(this, uri, name, tune ? OVERRIDES : null)) {
                    status.setText(R.string.request_sent);
                } else {
                    toast(getString(R.string.open_failed));
                }
            });
        }).start();
    }

    private void disconnect() {
        if (!MagicV2Ray.disconnect(this)) toast(getString(R.string.open_failed));
    }

    private void refreshMagic() {
        Context app = getApplicationContext();
        new Thread(() -> {
            MagicV2Ray.Info info = MagicV2Ray.info(app);
            ui.post(() -> {
                magic = info;
                renderStatus();
            });
        }).start();
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (requestCode == ChainPage.REQUEST_NODE_ACCESS) chain.loadNodes();
    }

    @Override
    protected void onStart() {
        super.onStart();
        receiver = MagicV2Ray.listen(this, event -> refreshMagic());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshMagic();
        if (page == PAGE_CHAIN) chain.loadNodes();
        if (data != null) {
            refreshIfStale();
            render();
        }
    }

    @Override
    protected void onStop() {
        MagicV2Ray.unlisten(this, receiver);
        receiver = null;
        super.onStop();
    }

    // ------------------------------------------------------------------ helpers

    private TextView stat(LinearLayout row) {
        TextView t = Ui.text(this, "", 13, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setLines(2);
        t.setPadding(dp(4), dp(10), dp(4), dp(10));
        t.setBackground(Ui.box(this, Ui.CARD, Ui.LINE, 12));
        row.addView(t, Ui.cell(this));
        return t;
    }

    private TextView label(String s) {
        TextView t = Ui.text(this, s, 13, Ui.MUTED, true);
        t.setPadding(dp(4), dp(10), dp(4), dp(2));
        return t;
    }

    private Spinner choice(String[] labels, IntConsumer onPick) {
        Spinner s = Ui.spinner(this);
        Ui.fill(s, Arrays.asList(labels));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                onPick.accept(position);
                renderList();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        return s;
    }

    private LinearLayout pair(View a, View b) {
        LinearLayout r = Ui.row(this);
        r.addView(a, Ui.cell(this));
        r.addView(b, Ui.cell(this));
        return r;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int dp(int v) {
        return Ui.dp(this, v);
    }
}
