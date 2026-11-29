package com.freeproxy.hub;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Client of the Magic V2Ray external API, trimmed from the public-domain example
 * github.com/vincentng295/Magic_V2Ray-API-example (info, state events, connect, disconnect).
 */
final class MagicV2Ray {

    /** Package of Magic V2Ray. */
    static final String PKG = "com.huskydg.magicv2ray";

    /** Activity action: ask for a connection. Extras: uri (String, optional with overrides), name (String), exclude (String[]), overrides (JSON String). */
    static final String ACTION_CONNECT = "com.huskydg.magicv2ray.action.CONNECT";
    /** Activity action: end the external session (no extras, no confirmation). */
    static final String ACTION_DISCONNECT = "com.huskydg.magicv2ray.action.DISCONNECT";

    /** Authority of the read-only provider that answers {@link #METHOD_INFO} and {@link #METHOD_STATE}. */
    static final String AUTHORITY = "com.huskydg.magicv2ray.api";
    private static final Uri PROVIDER = Uri.parse("content://" + AUTHORITY);
    /** Observe this Uri with a ContentObserver to learn that the state changed (then call {@link #state}). */
    static final Uri STATE_URI = Uri.parse("content://" + AUTHORITY + "/state");
    /** provider.call(): version, API level, features and state. Bundle: json, versionName, versionCode, apiLevel, mode, connected, known. */
    static final String METHOD_INFO = "getInfo";
    /** provider.call(): only the state. Bundle: json, connected, known, mode. */
    static final String METHOD_STATE = "getState";
    /** provider.call() (API level 2): the node in use. Bundle: status, level, json, connected, source. Needs the user's permission. */
    static final String METHOD_ACTIVE_NODE = "getActiveNode";
    /** Activity action (API level 2): asks the user to let this app read nodes. Start it with startActivityForResult. */
    static final String ACTION_REQUEST_NODE_ACCESS = "com.huskydg.magicv2ray.action.REQUEST_NODE_ACCESS";

    /** Broadcast sent on every connect / disconnect, see {@link StateEvent}. */
    static final String EVENT_STATE_CHANGED = "com.huskydg.magicv2ray.event.STATE_CHANGED";

    /** Feature names found in {@code api.features} of the info JSON. */
    static final String FEATURE_INFO = "info";
    static final String FEATURE_STATE_EVENTS = "state_events";
    static final String FEATURE_NODES = "nodes";
    static final String FEATURE_NODE_ACCESS_REQUEST = "node_access_request";
    static final String FEATURE_CONNECT_FREEDOM = "connect_freedom";
    static final String FEATURE_CONNECT_NODEID = "connect_nodeid";
    /** API level 3. */
    static final String FEATURE_OVERRIDES_UNLIMITED = "overrides_unlimited";
    static final String FEATURE_OVERRIDES_URI = "overrides_uri";
    static final String FEATURE_CUSTOM_ASSETS = "custom_assets";
    static final String FEATURE_CONNECT_POLICYGROUP = "connect_policygroup";

    static final String FEATURE_CONNECT_CHAIN = "connect_chain";
    /** provider.call() (API level 2): the user's nodes. Needs the user's permission. */
    static final String METHOD_NODES = "getNodes";

    private MagicV2Ray() {
    }

    // ------------------------------------------------------------------ the user's nodes (API level 2)

    /** One of the user's nodes. Only the id, name and protocol are kept: {@code nodeid://<id>} is enough to connect. */
    static final class Node {
        final String id;
        final String name;
        final String protocol;

        Node(String id, String name, String protocol) {
            this.id = id;
            this.name = name;
            this.protocol = protocol;
        }
    }

    static final class Nodes {
        /** "ok", "permission_required", "unknown_caller", "unavailable" or "unsupported". */
        String status = "unsupported";
        /** Id of the node the user selected in Magic V2Ray. */
        String activeId = "";
        final List<Node> list = new ArrayList<>();
    }

    /** BLOCKS: background thread only. Never returns null and never throws. */
    static Nodes nodes(Context c) {
        Nodes out = new Nodes();
        Bundle b = callProvider(c, METHOD_NODES);
        if (b == null || b.getString("status") == null) return out;
        out.status = b.getString("status");
        if (!"ok".equals(out.status)) return out;
        try {
            JSONObject j = new JSONObject(b.getString("json", "{}"));
            out.activeId = j.optString("activeId");
            JSONArray a = j.getJSONArray("nodes");
            for (int i = 0; i < a.length(); i++) {
                JSONObject n = a.optJSONObject(i);
                if (n != null) out.list.add(new Node(n.optString("id"), n.optString("name"), n.optString("protocol")));
            }
        } catch (Exception e) {
            out.status = "unavailable";
        }
        return out;
    }

    /** Asks the user to let this app read nodes (anonymous level). Result comes to onActivityResult. */
    static boolean requestNodeAccess(Activity a, int requestCode) {
        try {
            a.startActivityForResult(new Intent(ACTION_REQUEST_NODE_ACCESS).setPackage(PKG), requestCode);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ 3. info

    /**
     * What {@link #info} learned about the installed Magic V2Ray.
     * <ul>
     *   <li>{@code installed == false}: not installed (or hidden from us: see rule 1 above);</li>
     *   <li>{@code installed && apiLevel == 0}: installed but older than API level 1 (no info, no events);</li>
     *   <li>{@code apiLevel >= 1}: everything else is filled in.</li>
     * </ul>
     */
    static final class Info {
        boolean installed;
        String versionName = "";
        long versionCode;
        /** 0 = too old for info / events. Grows when the API gets new things. */
        int apiLevel;
        /** "root" or "nonroot". */
        String mode = "";
        /** True while the proxy runs. Only meaningful when {@link #stateKnown}. */
        boolean connected;
        /** False in root mode when the state could not be read (no root granted, service not running). */
        boolean stateKnown;
        /** Is an external session (a connect from an app) active, and who started it. */
        boolean sessionActive;
        String sessionName = "";
        String sessionCaller = "";
        /** The complete answer, for anything not exposed as a field (api.actions, api.schemes, api.overrides ...). */
        JSONObject raw = new JSONObject();

        /** True if {@code api.features} of the answer lists {@code feature} (e.g. {@link #FEATURE_STATE_EVENTS}). */
        boolean has(String feature) {
            JSONObject api = raw.optJSONObject("api");
            JSONArray f = api == null ? null : api.optJSONArray("features");
            for (int i = 0; f != null && i < f.length(); i++) {
                if (feature.equals(f.optString(i))) return true;
            }
            return false;
        }

        /** True when overrides may travel as a file: API level 3 and feature {@code overrides_uri}. */
        boolean supportsOverridesFile() {
            return apiLevel >= 3 && has(FEATURE_OVERRIDES_URI);
        }

        /** {@code api.limits.<key>} of the answer (e.g. {@code overridesFileBytes}, {@code assetFiles}), "" if unknown. */
        String limit(String key) {
            JSONObject api = raw.optJSONObject("api");
            JSONObject l = api == null ? null : api.optJSONObject("limits");
            return l == null ? "" : l.optString(key);
        }

        /** One line about the level 3 features, e.g. "API 3: overridesUri (max 64 MB), assets, policygroup". */
        String level3() {
            if (apiLevel < 3) return "API level 3 features: not available";
            long bytes = 0;
            try {
                bytes = Long.parseLong(limit("overridesFileBytes"));
            } catch (NumberFormatException ignored) {
                // keep 0: the limit is not shown
            }
            return "API level 3: overridesUri" + (bytes > 0 ? " (max " + bytes / (1024 * 1024) + " MB)" : "")
                    + (has(FEATURE_CUSTOM_ASSETS) ? ", assets" : "")
                    + (has(FEATURE_CONNECT_POLICYGROUP) ? ", policygroup" : "");
        }

        /** One line for a status label, e.g. "Magic V2Ray v2.5-alpha (API 1, root) - connected". */
        String summary() {
            if (!installed) return "Magic V2Ray is not installed";
            if (apiLevel < 1) return "Magic V2Ray " + versionName + " (too old: no info / state events)";
            return "Magic V2Ray " + versionName + " (API " + apiLevel + ", " + mode + ") - "
                    + (!stateKnown ? "state unknown" : connected ? "connected" : "not connected")
                    + (sessionActive ? ", session \"" + sessionName + "\"" : "");
        }
    }

    /**
     * Asks Magic V2Ray for its version, API level and current state ({@link #METHOD_INFO}).
     * BLOCKS (see rule 4): call it from a background thread. Never returns null and never throws.
     */
    static Info info(Context c) {
        Info out = new Info();
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(PKG, 0);
            out.installed = true;
            out.versionName = pi.versionName == null ? "" : pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return out;
        }
        Bundle b = callProvider(c, METHOD_INFO);
        if (b == null) return out;                      // installed, but it has no provider: older than API level 1
        try {
            JSONObject j = new JSONObject(b.getString("json", "{}"));
            out.raw = j;
            out.versionName = j.optString("versionName", out.versionName);
            out.versionCode = j.optLong("versionCode");
            out.apiLevel = j.optJSONObject("api") == null ? 0 : j.getJSONObject("api").optInt("level");
            out.mode = j.optString("mode");
            JSONObject st = j.optJSONObject("state");
            if (st != null) {
                out.connected = st.optBoolean("connected");
                out.stateKnown = st.optBoolean("known");
                JSONObject s = st.optJSONObject("session");
                if (s != null) {
                    out.sessionActive = s.optBoolean("active");
                    out.sessionName = s.optString("name");
                    out.sessionCaller = s.optString("caller");
                }
            }
        } catch (Exception ignored) {
            // an answer we cannot read: keep what we have
        }
        return out;
    }

    /**
     * Cheap "is the proxy up right now?" ({@link #METHOD_STATE}). BLOCKS, background thread only.
     * @return TRUE / FALSE, or null when Magic V2Ray cannot say (not installed, too old, state unknown)
     */
    static Boolean state(Context c) {
        Bundle b = callProvider(c, METHOD_STATE);
        if (b == null || !b.getBoolean("known")) return null;
        return b.getBoolean("connected");
    }

    private static Bundle callProvider(Context c, String method) {
        try {
            return c.getContentResolver().call(PROVIDER, method, null, null);
        } catch (RuntimeException e) {
            // IllegalArgumentException: no such provider (old Magic V2Ray / not visible); SecurityException, DeadObject ...
            return null;
        }
    }

    // ------------------------------------------------------------------ 5. state events

    /**
     * One {@link #EVENT_STATE_CHANGED} broadcast. Read with {@link #parse(Intent)}.
     * Extras on the wire: state, connected, reason, session, sessionName, caller, mode, time, seq.
     */
    static final class StateEvent {
        /** true = the proxy is up, false = it went down (this is the "Magic V2Ray disconnected" signal). */
        boolean connected;
        /**
         * Why: "started", "session_started" (up, a session is the cause), "session_ended" (the external session ended),
         * "stopped" (stopped normally), "error" (engine failed / VPN permission revoked), "crashed". Treat unknown
         * values like "stopped": new reasons may be added.
         */
        String reason = "";
        /** An external session (a connect from an app) is involved in this change. */
        boolean session;
        /** Name of that session, as given in the {@code name} extra of the connect (or the app's label). */
        String sessionName = "";
        /** Package that started the session, "" when Magic V2Ray could not tell (deep link, old Android). */
        String caller = "";
        /** "root" or "nonroot". */
        String mode = "";
        /** System.currentTimeMillis() of Magic V2Ray when it happened. */
        long time;
        /** Counter, grows with every event of one Magic V2Ray process. With {@link #time} it identifies an event. */
        long seq;

        @Override
        public String toString() {
            return (connected ? "connected" : "disconnected") + " (" + reason + ")"
                    + (session ? ", session \"" + sessionName + "\"" : "");
        }
    }

    /** Receives events from {@link #listen}. Called on the main thread. */
    interface Listener {
        void onState(StateEvent event);
    }

    /** The event inside {@code i}, or null when {@code i} is not a state event. */
    static StateEvent parse(Intent i) {
        if (i == null || !EVENT_STATE_CHANGED.equals(i.getAction())) return null;
        StateEvent e = new StateEvent();
        e.connected = i.getBooleanExtra("connected", false);
        e.reason = nz(i.getStringExtra("reason"));
        e.session = i.getBooleanExtra("session", false);
        e.sessionName = nz(i.getStringExtra("sessionName"));
        e.caller = nz(i.getStringExtra("caller"));
        e.mode = nz(i.getStringExtra("mode"));
        e.time = i.getLongExtra("time", 0);
        e.seq = i.getLongExtra("seq", 0);
        return e;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /**
     * Starts listening for state events. Keep the returned receiver and give it to {@link #unlisten} when you stop
     * caring (e.g. in the service's onDestroy). It lives as long as {@code c}: register it in an Activity's onStart / unregister in onStop, or in a Service for a longer time.
     *
     * <p>Duplicates (the same event as a normal broadcast and as one addressed to this package) are dropped.
     * The listener runs on the main thread.
     */
    static BroadcastReceiver listen(Context c, final Listener listener) {
        BroadcastReceiver r = new BroadcastReceiver() {
            private long lastSeq = -1, lastTime = -1;

            @Override
            public void onReceive(Context ctx, Intent i) {
                StateEvent e = parse(i);
                if (e == null) return;
                if (e.seq == lastSeq && e.time == lastTime) return;     // second copy of the same event
                lastSeq = e.seq;
                lastTime = e.time;
                listener.onState(e);
            }
        };
        IntentFilter f = new IntentFilter(EVENT_STATE_CHANGED);
        // The sender is another app: the receiver must be exported (the flag exists from Android 13).
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
        else c.registerReceiver(r, f);
        return r;
    }

    /** Stops {@link #listen}. Safe to call twice. */
    static void unlisten(Context c, BroadcastReceiver r) {
        if (r == null) return;
        try {
            c.unregisterReceiver(r);
        } catch (IllegalArgumentException ignored) {
            // already unregistered
        }
    }

    // ------------------------------------------------------------------ 1. connect

    /** True if Magic V2Ray is installed and knows the connect API. */
    static boolean available(Activity a) {
        Intent i = new Intent(ACTION_CONNECT).setPackage(PKG);
        return i.resolveActivity(a.getPackageManager()) != null;
    }

    /**
     * Asks for a temporary session. The user confirms it in Magic V2Ray.
     * @param uri       a node link (socks5://, http://) or policygroup://
     * @param overrides settings JSON for this session only, or null
     */
    static boolean connect(Activity a, String uri, String name, String overrides) {
        Intent i = new Intent(ACTION_CONNECT)
                .setPackage(PKG)
                .putExtra("uri", uri)
                .putExtra("name", name)
                // keep this app outside the VPN, so the list can be refreshed even when a proxy dies
                .putExtra("exclude", new String[]{a.getPackageName()});
        if (overrides != null) i.putExtra("overrides", overrides);
        return start(a, i);
    }

    // ------------------------------------------------------------------ 2. disconnect

    /** Ends the external session (the user's own node and settings come back). */
    static boolean disconnect(Activity a) {
        return start(a, new Intent(ACTION_DISCONNECT).setPackage(PKG));
    }

    private static boolean start(Activity a, Intent i) {
        try {
            a.startActivity(i);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        }
    }
}
