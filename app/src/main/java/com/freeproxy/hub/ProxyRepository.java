package com.freeproxy.hub;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Downloads the ProxyScrape JSON list and keeps the last copy on disk. Call from a background thread. */
final class ProxyRepository {

    static final String API = "https://api.proxyscrape.com/v4/free-proxy-list/get"
            + "?request=display_proxies&proxy_format=protocolipport&format=json";
    private static final int PAGE = 2000;
    private static final int MAX_PAGES = 5;
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    static final class Snapshot {
        final List<Proxy> proxies = new ArrayList<>();
        long fetchedAt;
    }

    private ProxyRepository() {
    }

    static Snapshot download(Context c) throws IOException, JSONException {
        JSONArray all = new JSONArray();
        for (int page = 0; page < MAX_PAGES; page++) {
            JSONObject j = new JSONObject(get(API + "&limit=" + PAGE + "&skip=" + (page * PAGE)));
            JSONArray a = j.getJSONArray("proxies");
            for (int i = 0; i < a.length(); i++) all.put(a.get(i));
            if (!j.optBoolean("nextpage") || a.length() == 0) break;
        }
        if (all.length() == 0) throw new IOException("empty list");
        long now = System.currentTimeMillis();
        JSONObject saved = new JSONObject().put("fetchedAt", now).put("proxies", all);
        AtomicFile file = file(c);
        FileOutputStream out = file.startWrite();
        try {
            out.write(saved.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
        }
        return parse(saved);
    }

    /** The saved copy, or null when there is none. */
    static Snapshot cached(Context c) {
        try {
            return parse(new JSONObject(new String(file(c).readFully(), StandardCharsets.UTF_8)));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    private static AtomicFile file(Context c) {
        return new AtomicFile(new File(c.getFilesDir(), "proxies.json"));
    }

    private static String get(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        h.setRequestProperty("Accept", "application/json");
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bytes.write(buf, 0, n);
                    if (bytes.size() > MAX_BYTES) throw new IOException("response too large");
                }
                return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            h.disconnect();
        }
    }

    private static Snapshot parse(JSONObject j) throws JSONException {
        Snapshot s = new Snapshot();
        s.fetchedAt = j.optLong("fetchedAt");
        JSONArray a = j.getJSONArray("proxies");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Proxy p = new Proxy();
            p.protocol = text(o, "protocol").toLowerCase(java.util.Locale.ROOT);
            p.ip = text(o, "ip");
            p.port = o.optInt("port");
            p.alive = o.optBoolean("alive");
            p.ssl = o.optBoolean("ssl");
            p.anonymity = text(o, "anonymity");
            p.timeout = o.optDouble("timeout", 0);
            p.averageTimeout = o.optDouble("average_timeout", 0);
            p.timesAlive = o.optLong("times_alive");
            p.timesDead = o.optLong("times_dead");
            JSONObject d = o.optJSONObject("ip_data");
            if (d != null) {
                p.country = text(d, "country");
                p.countryCode = text(d, "countryCode");
                p.city = text(d, "city");
                p.isp = text(d, "isp");
            }
            if (p.validAddress()) s.proxies.add(p);
        }
        return s;
    }

    private static String text(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key);
    }
}
