package com.npiptv.app.data;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Which of the provider's hosts to ask first, and when a host (not just a channel) is to blame. */
public final class HostPlan {
    private HostPlan() {}

    private static final Pattern HTTP = Pattern.compile("^HTTP (\\d{3})$");

    /**
     * The same address on every host, best first: the host that last played this item, then
     * (when the original is down) the one that last played anything, then the original and the
     * rest as listed. Hosts that recently did not answer come last but are never left out.
     */
    public static List<String> order(String url, String working, String lastGood,
                                     List<String> hosts, Collection<String> bad) {
        String origin = Util.hostOf(url);
        List<String> out = new ArrayList<>();
        if (origin.isEmpty()) { out.add(url == null ? "" : url); return out; }
        List<String> bases = new ArrayList<>();
        bases.add(origin);
        for (String h : hosts) if (!has(bases, h)) bases.add(h);
        String first = has(bases, working) ? working : has(bad, origin) ? lastGood : origin;
        for (int down = 0; down < 2; down++) {
            for (int pass = 0; pass < 2; pass++) {
                for (String b : bases) {
                    if (has(bad, b) == (down == 1) && b.equalsIgnoreCase(first) == (pass == 0)) {
                        out.add(b.equals(origin) ? url : Util.swapHost(url, b));
                    }
                }
            }
        }
        return out;
    }

    private static boolean has(Collection<String> list, String host) {
        if (host != null) for (String s : list) if (s.equalsIgnoreCase(host)) return true;
        return false;
    }

    /** True when the host itself is unreachable; a 404 or a stream that breaks off is only that stream. */
    public static boolean down(Throwable e, int httpCode) {
        if (httpCode == 407 || Net.proxyDown(e)) return false;
        for (int depth = 0; e != null && depth < 10; e = e.getCause(), depth++) {
            if (e instanceof java.net.ConnectException || e instanceof java.net.UnknownHostException
                    || e instanceof java.net.NoRouteToHostException
                    || e instanceof javax.net.ssl.SSLException) return true;
            String msg = e.getMessage() == null ? "" : e.getMessage();
            // A read timeout is the stream's fault, a connect timeout the host's.
            if (e instanceof java.net.SocketTimeoutException && msg.contains("connect")) return true;
            Matcher m = HTTP.matcher(msg);
            if (m.find()) httpCode = Integer.parseInt(m.group(1));
        }
        return httpCode >= 502 && httpCode <= 504 || httpCode >= 520 && httpCode <= 530;
    }
}
