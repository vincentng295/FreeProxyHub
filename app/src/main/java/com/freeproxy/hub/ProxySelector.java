package com.freeproxy.hub;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Filtering, ranking and connect uris. Plain Java. */
final class ProxySelector {

    static final int MAX_MEMBERS = 256;

    enum Sort { BEST, LATENCY, UPTIME, COUNTRY }

    /** "" means "any" for the text fields; 0 means "any" for maxLatency. */
    static final class Filter {
        String protocol = "";
        String countryCode = "";
        String anonymity = "";
        String query = "";
        int maxLatency;
        boolean httpsOnly;
    }

    private ProxySelector() {
    }

    static boolean matches(Proxy p, Filter f) {
        if (!f.protocol.isEmpty() && !f.protocol.equals(p.protocol)) return false;
        if (!f.countryCode.isEmpty() && !f.countryCode.equals(p.countryCode)) return false;
        if (!f.anonymity.isEmpty() && !f.anonymity.equals(p.anonymity)) return false;
        if (f.maxLatency > 0 && (p.timeout <= 0 || p.timeout > f.maxLatency)) return false;
        if (f.httpsOnly && !p.ssl) return false;
        if (!f.query.isEmpty()) {
            String all = (p.ip + ":" + p.port + " " + p.country + " " + p.countryCode + " " + p.city + " " + p.isp)
                    .toLowerCase(Locale.ROOT);
            if (!all.contains(f.query.trim().toLowerCase(Locale.ROOT))) return false;
        }
        return true;
    }

    static List<Proxy> filter(List<Proxy> all, Filter f, Sort sort) {
        List<Proxy> out = new ArrayList<>();
        for (Proxy p : all) if (matches(p, f)) out.add(p);
        Comparator<Proxy> c;
        switch (sort) {
            case LATENCY:
                c = Comparator.comparingDouble(p -> p.timeout > 0 ? p.timeout : Double.MAX_VALUE);
                break;
            case UPTIME:
                c = Comparator.comparingDouble(p -> -p.reliability());
                break;
            case COUNTRY:
                c = Comparator.<Proxy, String>comparing(p -> p.country).thenComparingDouble(Proxy::score);
                break;
            default:
                c = Comparator.comparingDouble(Proxy::score);
        }
        Collections.sort(out, c);
        return out;
    }

    /** Usable in automatic mode: alive, dialable by Magic V2Ray and able to carry HTTPS. */
    static boolean autoEligible(Proxy p) {
        return p.alive && p.ssl && p.supported();
    }

    /** The best (at most 256) distinct proxies for a protocol ("" = any) and a country ("" = all). */
    static List<Proxy> best(List<Proxy> all, String protocol, String countryCode) {
        Filter f = new Filter();
        f.protocol = protocol;
        f.countryCode = countryCode;
        List<Proxy> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Proxy p : filter(all, f, Sort.BEST)) {
            if (!autoEligible(p) || !seen.add(p.uri())) continue;
            out.add(p);
            if (out.size() == MAX_MEMBERS) break;
        }
        return out;
    }

    /** policygroup://localhost/?members=&lt;urlencoded JSON array&gt;&amp;type=leastPing (2 to 256 members). */
    static String policyGroup(List<Proxy> members) {
        if (members.size() < 2 || members.size() > MAX_MEMBERS) {
            throw new IllegalArgumentException("a policy group needs 2 to 256 members");
        }
        StringBuilder json = new StringBuilder("[");
        for (Proxy p : members) {
            if (json.length() > 1) json.append(',');
            // uri() holds only scheme, address and port (validated): nothing to escape in JSON
            json.append('"').append(p.uri()).append('"');
        }
        json.append(']');
        return "policygroup://localhost/?members=" + encode(json.toString()) + "&type=leastPing";
    }

    /** True for an id that may go into {@code nodeid://<id>}. */
    static boolean validNodeId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{1,64}");
    }

    /**
     * chain://localhost/?hopList=&lt;urlencoded JSON array&gt;. The first hop is dialled from the device, the last one is
     * the exit: here the user's own node comes first and the public proxy is the exit.
     */
    static String chain(String entryNodeId, Proxy exit) {
        if (!validNodeId(entryNodeId) || !exit.supported()) {
            throw new IllegalArgumentException("invalid chain hop");
        }
        String json = "[\"nodeid://" + entryNodeId + "\",\"" + exit.uri() + "\"]";
        return "chain://localhost/?hopList=" + encode(json);
    }

    private static String encode(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");     // no spaces in the input, so no "+" issue
        } catch (java.io.UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }
}
