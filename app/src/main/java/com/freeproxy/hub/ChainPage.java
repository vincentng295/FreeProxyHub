package com.freeproxy.hub;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.AdapterView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Chain mode: device -> one of the user's Magic V2Ray nodes -> a ProxyScrape proxy (exit) -> Internet.
 * A policy group cannot contain chains, so exactly one exit is used; in automatic mode it is the best ranked
 * proxy, and the user can step to the next one.
 */
final class ChainPage {

    static final int REQUEST_NODE_ACCESS = 43;
    private static final String[] PROTOCOLS = {"", "http", "socks5"};

    /** What the page needs from the activity. */
    interface Host {
        /** The downloaded list, empty before the first download. */
        List<Proxy> proxies();

        /** The proxy selected on the manual page, or null. */
        Proxy chosen();

        void showManual();

        void sendChain(String uri, String name);
    }

    final ScrollView view;

    private final Activity activity;
    private final Host host;
    private final SharedPreferences prefs;
    private final Spinner nodeSpinner;
    private final TextView nodeStatus, accessButton, autoChip, manualChip, nextButton, chooseButton, path, connectButton;
    private final TextView[] protocolChips = new TextView[PROTOCOLS.length];
    private final LinearLayout autoOptions;
    private final CountryPicker country;

    private final List<MagicV2Ray.Node> nodes = new ArrayList<>();
    private String nodeId;
    private String protocol;
    private boolean manualExit;
    /** Uri of the automatic exit the user stepped to; "" = the best one. */
    private String autoExit = "";
    private boolean loadingNodes;

    ChainPage(Activity activity, SharedPreferences prefs, Host host) {
        this.activity = activity;
        this.prefs = prefs;
        this.host = host;
        nodeId = prefs.getString("chainNode", "");
        protocol = prefs.getString("chainProtocol", "");
        manualExit = prefs.getBoolean("chainManual", false);

        view = new ScrollView(activity);
        LinearLayout page = Ui.column(activity);
        view.addView(page);

        page.addView(label(R.string.chain_entry));
        nodeStatus = Ui.text(activity, "", 13, Ui.MUTED, false);
        page.addView(nodeStatus, Ui.wide(activity));
        accessButton = Ui.button(activity, activity.getString(R.string.chain_allow), Ui.CARD, this::requestAccess);
        page.addView(accessButton, Ui.wide(activity));
        nodeSpinner = Ui.spinner(activity);
        nodeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                if (position < 0 || position >= nodes.size()) return;
                nodeId = nodes.get(position).id;
                prefs.edit().putString("chainNode", nodeId).apply();
                render();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        page.addView(nodeSpinner, Ui.wide(activity));

        page.addView(label(R.string.chain_exit));
        LinearLayout source = Ui.row(activity);
        autoChip = Ui.button(activity, activity.getString(R.string.tab_auto), Ui.CARD, () -> setManualExit(false));
        manualChip = Ui.button(activity, activity.getString(R.string.chain_from_list), Ui.CARD, () -> setManualExit(true));
        source.addView(autoChip, Ui.cell(activity));
        source.addView(manualChip, Ui.cell(activity));
        page.addView(source);

        autoOptions = Ui.column(activity);
        LinearLayout chips = Ui.row(activity);
        String[] names = {activity.getString(R.string.all), "HTTP", "SOCKS5"};
        for (int i = 0; i < PROTOCOLS.length; i++) {
            final String value = PROTOCOLS[i];
            protocolChips[i] = Ui.button(activity, names[i], Ui.CARD, () -> {
                protocol = value;
                autoExit = "";
                prefs.edit().putString("chainProtocol", value).apply();
                update();
            });
            chips.addView(protocolChips[i], Ui.cell(activity));
        }
        autoOptions.addView(chips);
        country = new CountryPicker(Ui.spinner(activity), activity.getString(R.string.auto_all_countries),
                prefs.getString("chainCountry", ""), code -> {
            autoExit = "";
            prefs.edit().putString("chainCountry", code).apply();
            render();
        });
        autoOptions.addView(country.view, Ui.wide(activity));
        nextButton = Ui.button(activity, activity.getString(R.string.chain_next), Ui.CARD, this::nextExit);
        autoOptions.addView(nextButton, Ui.wide(activity));
        page.addView(autoOptions);

        chooseButton = Ui.button(activity, activity.getString(R.string.chain_choose), Ui.CARD, host::showManual);
        page.addView(chooseButton, Ui.wide(activity));

        path = Ui.text(activity, "", 14, Ui.TEXT, false);
        int pad = Ui.dp(activity, 14);
        path.setPadding(pad, pad, pad, pad);
        path.setBackground(Ui.box(activity, Ui.CARD, Ui.LINE, 12));
        page.addView(path, Ui.wide(activity));

        connectButton = Ui.button(activity, activity.getString(R.string.chain_connect), Ui.ACCENT, this::connect);
        connectButton.setTextSize(18);
        connectButton.setMinHeight(Ui.dp(activity, 60));
        page.addView(connectButton, Ui.wide(activity));

        TextView note = Ui.text(activity, activity.getString(R.string.chain_note), 12, Ui.AMBER, false);
        note.setPadding(0, Ui.dp(activity, 10), 0, Ui.dp(activity, 10));
        page.addView(note);

        nodeStatus.setText(R.string.chain_loading);
        accessButton.setVisibility(View.GONE);
        nodeSpinner.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ the user's node

    /** Reads the node list in the background. Never prompts. */
    void loadNodes() {
        if (loadingNodes) return;
        loadingNodes = true;
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            // below API level 3 the nodes are not read at all (the status stays "unsupported")
            MagicV2Ray.Nodes result = MagicV2Ray.info(app).apiLevel >= 3 ? MagicV2Ray.nodes(app) : new MagicV2Ray.Nodes();
            activity.runOnUiThread(() -> {
                loadingNodes = false;
                showNodes(result);
            });
        }).start();
    }

    private void showNodes(MagicV2Ray.Nodes result) {
        nodes.clear();
        List<String> labels = new ArrayList<>();
        for (MagicV2Ray.Node n : result.list) {
            // a chain cannot be a hop of another chain; groups and the direct node are no entry either
            String p = n.protocol.toLowerCase(Locale.ROOT);
            if (!ProxySelector.validNodeId(n.id) || p.equals("chain") || p.equals("policygroup") || p.equals("freedom")) {
                continue;
            }
            nodes.add(n);
            labels.add(n.name + "  ·  " + p.toUpperCase(Locale.ROOT));
        }
        boolean needAccess = "permission_required".equals(result.status);
        accessButton.setVisibility(needAccess ? View.VISIBLE : View.GONE);
        nodeSpinner.setVisibility(nodes.isEmpty() ? View.GONE : View.VISIBLE);
        nodeStatus.setVisibility(nodes.isEmpty() ? View.VISIBLE : View.GONE);
        if (needAccess) nodeStatus.setText(R.string.chain_need_access);
        else if ("unsupported".equals(result.status)) nodeStatus.setText(R.string.chain_unsupported);
        else if (!"ok".equals(result.status)) nodeStatus.setText(R.string.chain_unavailable);
        else nodeStatus.setText(R.string.chain_no_nodes);

        // the saved choice, else the node selected in Magic V2Ray, else the first one
        int index = indexOf(nodeId);
        if (index < 0) index = indexOf(result.activeId);
        if (index < 0 && !nodes.isEmpty()) index = 0;
        if (index >= 0) nodeId = nodes.get(index).id;
        Ui.fill(nodeSpinner, labels);
        if (index >= 0) nodeSpinner.setSelection(index, false);
        render();
    }

    private int indexOf(String id) {
        for (int i = 0; i < nodes.size(); i++) if (nodes.get(i).id.equals(id)) return i;
        return -1;
    }

    private MagicV2Ray.Node node() {
        int i = indexOf(nodeId);
        return i < 0 ? null : nodes.get(i);
    }

    private void requestAccess() {
        if (!MagicV2Ray.requestNodeAccess(activity, REQUEST_NODE_ACCESS)) toast(R.string.open_failed);
    }

    // ------------------------------------------------------------------ the exit proxy

    private void setManualExit(boolean manual) {
        manualExit = manual;
        prefs.edit().putBoolean("chainManual", manual).apply();
        render();
    }

    private List<Proxy> candidates() {
        return ProxySelector.best(host.proxies(), protocol, country.selected());
    }

    private static int position(List<Proxy> list, String uri) {
        for (int i = 0; i < list.size(); i++) if (list.get(i).uri().equals(uri)) return i;
        return 0;
    }

    private void nextExit() {
        List<Proxy> list = candidates();
        if (list.isEmpty()) return;
        autoExit = list.get((position(list, autoExit) + 1) % list.size()).uri();
        render();
    }

    private Proxy exit() {
        if (manualExit) return host.chosen();
        List<Proxy> list = candidates();
        return list.isEmpty() ? null : list.get(position(list, autoExit));
    }

    // ------------------------------------------------------------------ rendering and connecting

    /** Call after the proxy list changed. */
    void update() {
        List<Proxy> usable = new ArrayList<>();
        for (Proxy p : host.proxies()) {
            if (ProxySelector.autoEligible(p) && (protocol.isEmpty() || protocol.equals(p.protocol))) usable.add(p);
        }
        if (!host.proxies().isEmpty()) country.update(usable);
        render();
    }

    void render() {
        Ui.paint(autoChip, manualExit ? Ui.CARD : Ui.ACCENT);
        Ui.paint(manualChip, manualExit ? Ui.ACCENT : Ui.CARD);
        for (int i = 0; i < PROTOCOLS.length; i++) {
            Ui.paint(protocolChips[i], PROTOCOLS[i].equals(protocol) ? Ui.ACCENT : Ui.CARD);
        }
        autoOptions.setVisibility(manualExit ? View.GONE : View.VISIBLE);
        chooseButton.setVisibility(manualExit ? View.VISIBLE : View.GONE);

        MagicV2Ray.Node entry = node();
        Proxy exit = exit();
        String first = entry == null ? activity.getString(R.string.chain_no_entry) : entry.name;
        String last;
        if (exit == null) {
            last = activity.getString(manualExit ? R.string.choose_first : R.string.no_match);
        } else {
            last = Ui.flag(exit.countryCode) + " " + exit.protocol.toUpperCase(Locale.ROOT) + " " + exit.ip + ":" + exit.port
                    + " (" + Math.round(exit.latency()) + " ms)";
            if (!manualExit) {
                List<Proxy> list = candidates();
                last += "  #" + (position(list, autoExit) + 1) + "/" + list.size();
            }
        }
        path.setText(activity.getString(R.string.chain_path, first, last));
        connectButton.setAlpha(entry == null || exit == null ? 0.5f : 1f);
    }

    private void connect() {
        MagicV2Ray.Node entry = node();
        Proxy exit = exit();
        if (entry == null) {
            toast(R.string.chain_no_entry);
            loadNodes();
            return;
        }
        if (exit == null) {
            toast(manualExit ? R.string.choose_first : R.string.no_suitable);
            return;
        }
        // "Allow once" expires and nodes can be deleted: check again before asking for the session
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            MagicV2Ray.Nodes now = MagicV2Ray.nodes(app);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                boolean present = false;
                for (MagicV2Ray.Node n : now.list) present |= n.id.equals(entry.id);
                if (!present) {
                    showNodes(now);
                    if ("permission_required".equals(now.status)) requestAccess();
                    else toast(R.string.chain_node_gone);
                    return;
                }
                host.sendChain(ProxySelector.chain(entry.id, exit), "Free Proxy Hub · Chain · " + exit.ip);
            });
        }).start();
    }

    private TextView label(int text) {
        TextView t = Ui.text(activity, activity.getString(text), 13, Ui.MUTED, true);
        t.setPadding(Ui.dp(activity, 4), Ui.dp(activity, 10), Ui.dp(activity, 4), Ui.dp(activity, 2));
        return t;
    }

    private void toast(int text) {
        Toast.makeText(activity, activity.getString(text), Toast.LENGTH_LONG).show();
    }
}
