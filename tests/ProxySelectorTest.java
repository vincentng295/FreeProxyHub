package com.freeproxy.hub;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;

public class ProxySelectorTest {
    static int checks;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    static Proxy p(String protocol, String ip, String cc, double ms) {
        Proxy p = new Proxy();
        p.protocol = protocol;
        p.ip = ip;
        p.port = 80;
        p.countryCode = cc;
        p.country = cc;
        p.alive = true;
        p.ssl = true;
        p.timeout = ms;
        p.averageTimeout = ms;
        p.timesAlive = 10;
        return p;
    }

    public static void main(String[] args) throws Exception {
        List<Proxy> all = new ArrayList<>();
        for (int i = 0; i < 400; i++) all.add(p(i % 2 == 0 ? "http" : "socks5", "10.0." + i / 250 + "." + i % 250, i < 10 ? "VN" : "US", 1000 - i));
        all.add(p("socks4", "10.9.9.1", "VN", 1));
        Proxy noSsl = p("http", "10.9.9.2", "VN", 1);
        noSsl.ssl = false;
        all.add(noSsl);
        Proxy dead = p("http", "10.9.9.3", "VN", 1);
        dead.alive = false;
        all.add(dead);
        all.add(p("http", "bad\"host", "VN", 1));
        all.add(p("http", "10.0.0.0", "VN", 1000));          // duplicate address

        List<Proxy> best = ProxySelector.best(all, "", "");
        check(best.size() == 256, "capped at 256");
        check(best.get(0).timeout == 601, "fastest eligible first");
        check(ProxySelector.best(all, "", "VN").size() == 10, "country, without socks4/no-ssl/dead/bad/duplicate");
        check(ProxySelector.best(all, "socks5", "VN").size() == 5, "protocol + country");
        check(ProxySelector.best(all, "socks4", "").isEmpty(), "socks4 never automatic");

        Proxy flaky = p("http", "1.1.1.1", "VN", 300);
        flaky.timesAlive = 1;
        flaky.timesDead = 20;
        check(flaky.score() > p("http", "2.2.2.2", "VN", 800).score(), "unreliable ranks lower");

        String uri = ProxySelector.policyGroup(best);
        check(uri.startsWith("policygroup://localhost/?members=%5B%22"), "prefix");
        check(uri.endsWith("&type=leastPing"), "type");
        check(uri.length() < 1024 * 1024, "within the size limit");
        String json = URLDecoder.decode(uri.substring(uri.indexOf('=') + 1, uri.indexOf('&')), "UTF-8");
        check(json.split(",").length == 256 && json.contains("\"" + best.get(0).uri() + "\""), "members");
        check(p("socks5", "2001:db8::1", "VN", 1).uri().equals("socks5://[2001:db8::1]:80"), "ipv6");
        try {
            ProxySelector.policyGroup(best.subList(0, 1));
            check(false, "one member must be refused");
        } catch (IllegalArgumentException expected) {
            checks++;
        }

        String chain = ProxySelector.chain("abc_-1", p("socks5", "9.9.9.9", "US", 1));
        check(chain.startsWith("chain://localhost/?hopList="), "chain prefix");
        check(URLDecoder.decode(chain.substring(chain.indexOf('=') + 1), "UTF-8")
                .equals("[\"nodeid://abc_-1\",\"socks5://9.9.9.9:80\"]"), "user node first, public proxy is the exit");
        try {
            ProxySelector.chain("a\"b", p("http", "9.9.9.9", "US", 1));
            check(false, "bad node id must be refused");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
        try {
            ProxySelector.chain("abc", p("socks4", "9.9.9.9", "US", 1));
            check(false, "socks4 exit must be refused");
        } catch (IllegalArgumentException expected) {
            checks++;
        }

        Proxy https = p("https", "9.9.9.9", "US", 1);
        check(!https.listed() && !https.supported(), "https proxies are dropped");
        check(p("http", "9.9.9.9", "US", 1).listed(), "http with ssl stays");

        ProxySelector.Filter f = new ProxySelector.Filter();
        f.maxLatency = 1;
        f.countryCode = "VN";
        check(ProxySelector.filter(all, f, ProxySelector.Sort.COUNTRY).size() == 4, "latency filter");
        System.out.println("ProxySelectorTest: " + checks + " checks passed");
    }
}
