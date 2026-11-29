package com.freeproxy.hub;

/** One entry of the ProxyScrape list. Plain Java (no Android), so it can be tested on the host. */
final class Proxy {
    String protocol = "";
    String ip = "";
    int port;
    String countryCode = "";
    String country = "";
    String city = "";
    String isp = "";
    String anonymity = "";
    boolean alive;
    boolean ssl;
    /** Latency of the last check, ms. */
    double timeout;
    double averageTimeout;
    long timesAlive;
    long timesDead;

    /** Magic V2Ray (Xray) can dial SOCKS5 and HTTP proxies; it has no SOCKS4 client. */
    boolean supported() {
        return ("socks5".equals(protocol) || "http".equals(protocol)) && validAddress();
    }

    /**
     * Whether the entry is kept at all. HTTPS proxies (TLS to the proxy itself) are dropped: Magic V2Ray does not
     * accept https:// nodes. This is not the {@link #ssl} flag, which marks an HTTP proxy that can tunnel HTTPS.
     */
    boolean listed() {
        return !"https".equals(protocol) && validAddress();
    }

    boolean validAddress() {
        return port > 0 && port <= 65535 && ip.matches("[0-9a-fA-F.:]+");
    }

    String uri() {
        String host = ip.indexOf(':') >= 0 ? "[" + ip + "]" : ip;
        return protocol + "://" + host + ":" + port;
    }

    /** Share of successful checks, smoothed so that a proxy seen only once does not look perfect. */
    double reliability() {
        return (timesAlive + 1.0) / (timesAlive + timesDead + 2.0);
    }

    double latency() {
        double now = timeout > 0 ? timeout : 10000;
        double avg = averageTimeout > 0 ? averageTimeout : now;
        return (now + avg) / 2;
    }

    /** Lower is better: latency, penalised by unreliability. */
    double score() {
        double r = reliability();
        return latency() / (r * r);
    }
}
