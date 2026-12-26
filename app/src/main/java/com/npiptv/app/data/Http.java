package com.npiptv.app.data;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.GZIPInputStream;

/** Tiny HTTP client used by all sources. */
public final class Http {
    private Http() {}

    /** A host that has not accepted within this time is down; slow answers are the read timeout. */
    private static final int CONNECT_MS = 10000;

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 12; NP IPTV) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36";

    public static String get(String url) throws IOException {
        return get(url, 25000);
    }

    public static String get(String url, int timeoutMs) throws IOException {
        HttpURLConnection c = open(url, timeoutMs);
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("HTTP " + code);
            return readText(c.getInputStream(), c.getContentEncoding());
        } finally {
            c.disconnect();
        }
    }

    /**
     * Connects and follows redirects. HttpURLConnection does not go from http to https or back by
     * itself, which many providers ask for.
     */
    static HttpURLConnection connect(String url, int connectMs, int readMs, String... headers) throws IOException {
        for (int hop = 0; ; hop++) {
            HttpURLConnection c = Net.open(url);
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            for (int i = 0; i + 1 < headers.length; i += 2) {
                if (headers[i + 1] != null && !headers[i + 1].isEmpty()) c.setRequestProperty(headers[i], headers[i + 1]);
            }
            int code = c.getResponseCode();
            String to = code >= 301 && code <= 308 && code != 304 ? c.getHeaderField("Location") : null;
            if (to == null || hop == 5) return c;
            url = new URL(c.getURL(), to).toString();
            c.disconnect();
            if (!url.startsWith("http://") && !url.startsWith("https://")) throw new IOException("HTTP " + code);
        }
    }

    private static HttpURLConnection open(String url, int connectMs, int readMs, String etag, String lastModified)
            throws IOException {
        return connect(url, Math.min(connectMs, CONNECT_MS), readMs, "User-Agent", UA, "Accept", "*/*",
                "Accept-Encoding", "gzip", "If-None-Match", etag, "If-Modified-Since", lastModified);
    }

    /** Unwrap a gzip payload that was served as a plain .gz file (no Content-Encoding). */
    public static InputStream maybeGunzip(InputStream in) throws IOException {
        if (in == null) return null;
        PushbackInputStream push = new PushbackInputStream(in, 2);
        byte[] head = new byte[2];
        int n = 0;
        while (n < 2) {
            int r = push.read(head, n, 2 - n);
            if (r < 0) break;
            n += r;
        }
        if (n > 0) push.unread(head, 0, n);
        if (n == 2 && (head[0] & 0xff) == 0x1f && (head[1] & 0xff) == 0x8b) {
            return new GZIPInputStream(push, 65536);
        }
        return push;
    }

    public static final class Conditional {
        public int code;
        public InputStream stream;
        public String etag = "";
        public String lastModified = "";
    }

    /** {@link #conditionalStream} that may be answered by one of the provider's reserve hosts. */
    static Conditional viaHosts(String url, final String etag, final String lastModified,
                                final int timeoutMs) throws IOException {
        return com.npiptv.app.App.get().store.viaHosts(url, new Store.Request<Conditional>() {
            @Override public Conditional at(String u) throws IOException {
                return conditionalStream(u, etag, lastModified, timeoutMs);
            }
        });
    }

    /** Conditional GET used by playlist/EPG caches. 304 => stream is null. */
    public static Conditional conditionalStream(String url, String etag, String lastModified,
                                                int timeoutMs) throws IOException {
        HttpURLConnection c = open(url, timeoutMs, timeoutMs * 2, etag, lastModified);
        Conditional out = new Conditional();
        out.code = c.getResponseCode();
        out.etag = c.getHeaderField("ETag");
        out.lastModified = c.getHeaderField("Last-Modified");
        if (out.code == 304) { c.disconnect(); return out; }
        if (out.code >= 400) c.disconnect();
        if (out.code >= 400) throw new IOException("HTTP " + out.code);
        InputStream in = CatalogProgress.count(c.getInputStream(), c.getContentLength());
        if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
        out.stream = new BufferedInputStream(in, 65536);
        return out;
    }

    /** Streamed response (gzip handled) for large JSON lists. Caller closes the stream. */
    public static InputStream stream(String url, int timeoutMs) throws IOException {
        HttpURLConnection c = open(url, timeoutMs, timeoutMs * 2, null, null);
        int code = c.getResponseCode();
        if (code >= 400) c.disconnect();
        if (code >= 400) throw new IOException("HTTP " + code);
        InputStream in = CatalogProgress.count(c.getInputStream(), c.getContentLength());
        if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
        return new BufferedInputStream(in, 65536);
    }

    public static byte[] bytes(String url, int timeoutMs) throws IOException {
        HttpURLConnection c = open(url, timeoutMs);
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private static HttpURLConnection open(String url, int timeoutMs) throws IOException {
        return open(url, timeoutMs, timeoutMs, null, null);
    }

    private static String readText(InputStream raw, String encoding) throws IOException {
        InputStream in = raw;
        if ("gzip".equalsIgnoreCase(encoding)) in = new GZIPInputStream(in);
        in = new BufferedInputStream(in, 65536);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }
}
