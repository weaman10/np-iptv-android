package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.io.IOException;
import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URL;
import java.util.Collections;
import java.util.List;

/** The user's own proxy (HTTP or SOCKS5). Everything the app fetches goes through it, or not at all. */
public final class Net {
    private Net() {}

    public static final class Config {
        public String type = "";   // "" = none | http | socks
        public String host = "", user = "", pass = "";
        public int port;

        public boolean on() { return !type.isEmpty() && !host.isEmpty() && port > 0; }
    }

    private static volatile Proxy proxy = Proxy.NO_PROXY;

    /** Called at start and whenever the setting changes. */
    public static synchronized void use(Config c) {
        // Unresolved: looking the proxy up here would be network on the UI thread.
        proxy = c.on() ? new Proxy("socks".equals(c.type) ? Proxy.Type.SOCKS : Proxy.Type.HTTP,
                InetSocketAddress.createUnresolved(c.host, c.port)) : Proxy.NO_PROXY;
        // The player opens its own connections and only listens to the selector. A new object each
        // time: Android keeps idle connections per selector, and an old direct one must not be reused.
        ProxySelector.setDefault(c.on() ? new Selector(proxy) : SYSTEM);
        Authenticator.setDefault(c.on() && !c.user.isEmpty() ? new Login(c) : null);
    }

    private static final ProxySelector SYSTEM = ProxySelector.getDefault();

    /** All connections outside the player are opened here. */
    public static HttpURLConnection open(String url) throws IOException {
        URL u = new URL(url);
        Proxy p = proxy;
        // Given explicitly, Android has no way round a proxy that does not answer.
        return (HttpURLConnection) (p == Proxy.NO_PROXY || local(u.getHost()) ? u.openConnection() : u.openConnection(p));
    }

    static boolean local(String host) {
        return host == null || host.equals("localhost") || host.startsWith("127.") || host.equals("::1") || host.equals("[::1]");
    }

    private static final class Selector extends ProxySelector {
        private final List<Proxy> through;
        Selector(Proxy p) { through = Collections.singletonList(p); }

        @Override public List<Proxy> select(URI uri) {
            return uri != null && uri.getHost() != null && local(uri.getHost())
                    ? Collections.singletonList(Proxy.NO_PROXY) : through;
        }

        /** Android tries a direct connection after a failed proxy, which would show the user's address: stop it here. */
        @Override public void connectFailed(URI uri, SocketAddress sa, IOException e) {
            Net.<RuntimeException>raise(new ProxyDown(e));
        }
    }

    /** The proxy, not the server, is the trouble: no reason to try another host. */
    static final class ProxyDown extends IOException {
        ProxyDown(IOException e) {
            super(text(String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT)), e);
        }

        private static String text(String why) {
            if (why.contains("auth")) return Lang.t("The proxy does not accept the login.");
            // Android logs in on the same connection; a proxy that hangs up after asking cannot be used for https.
            if (why.contains("unexpected end")) return Lang.t("The proxy closed the connection during login. Try SOCKS5 if it offers that.");
            return Lang.t("The proxy does not answer. Check it in Settings → Account.");
        }
    }

    /** The connection's callers expect an IOException, which connectFailed does not declare. */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void raise(Throwable e) throws T { throw (T) e; }

    static boolean proxyDown(Throwable e) {
        for (int depth = 0; e != null && depth < 10; e = e.getCause(), depth++) {
            if (e instanceof ProxyDown || String.valueOf(e.getMessage()).contains("407")) return true;
        }
        return false;
    }

    /** Android repeats a refused password for ever: three answers in a row for one address, then no more. */
    static final class Tries {
        private String url = "";
        private long at;
        private int count;

        boolean more(String asked, long now) {
            if (!asked.equals(url) || now - at > 3000) count = 0;
            url = asked;
            at = now;
            return ++count <= 3;
        }
    }

    /** Answers the proxy only, never a server that asks for a password. */
    private static final class Login extends Authenticator {
        private final Config c;
        Login(Config c) { this.c = c; }

        @Override protected PasswordAuthentication getPasswordAuthentication() {
            boolean asked = getRequestorType() == RequestorType.PROXY || "SOCKS5".equalsIgnoreCase(getRequestingProtocol());
            return asked && getRequestingPort() == c.port && tries.get().more(String.valueOf(getRequestingURL()), System.currentTimeMillis())
                    ? new PasswordAuthentication(c.user, c.pass.toCharArray()) : null;
        }

        private final ThreadLocal<Tries> tries = new ThreadLocal<Tries>() {
            @Override protected Tries initialValue() { return new Tries(); }
        };
    }

    /**
     * "socks5://user:pass@host:1080", "host:8080" or "host" with the port in its own field.
     * Fills {@code into}; false when there is no usable address.
     */
    public static boolean parse(String typed, String port, Config into) {
        String s = typed == null ? "" : typed.trim();
        String low = s.toLowerCase(java.util.Locale.ROOT);
        if (low.startsWith("socks")) into.type = "socks"; else if (low.startsWith("http")) into.type = "http";
        s = s.replaceFirst("^[A-Za-z0-9]+://", "").replaceFirst("/.*$", "");
        int at = s.lastIndexOf('@');
        if (at >= 0) {
            String login = s.substring(0, at);
            int colon = login.indexOf(':');
            into.user = colon < 0 ? login : login.substring(0, colon);
            into.pass = colon < 0 ? "" : login.substring(colon + 1);
            s = s.substring(at + 1);
        }
        String p = port == null ? "" : port.trim();
        int colon = s.lastIndexOf(':');
        if (colon >= 0 && s.indexOf(':') == colon) { p = s.substring(colon + 1); s = s.substring(0, colon); }
        into.host = s.trim();
        try { into.port = Integer.parseInt(p); } catch (NumberFormatException e) { into.port = 0; }
        return into.host.matches("[A-Za-z0-9._\\-]+|\\[?[0-9A-Fa-f:]+\\]?") && into.port > 0 && into.port < 65536;
    }
}
