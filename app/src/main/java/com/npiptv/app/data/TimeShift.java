package com.npiptv.app.data;

import com.npiptv.app.Lang;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.TransferListener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Pause and rewind in live TV. Records the channel to disk from the moment the viewer pauses or
 * rewinds; the player plays the recording, so the account still uses one connection.
 */
public final class TimeShift {
    public static final String URI = "timeshift://recording/list.m3u8";
    private static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    private static final double MAX_SEC = 3 * 3600;

    public interface Listener {
        /** The first segments are on disk; windowMs = how much there is to watch. */
        void ready(long windowMs);
        void failed();
    }

    private final String url;
    private final File dir;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<HlsList.Seg> segs = new ArrayList<>();   // guarded by this
    private long gapsBefore, bytes, nextSeq;
    private double seconds;
    private volatile boolean stopped;

    public TimeShift(Context c, String url, Listener listener) {
        this.url = url;
        this.listener = listener;
        File root = new File(c.getCacheDir(), "timeshift");
        clear(root);   // a recording left behind by a crash
        dir = new File(root, String.valueOf(System.currentTimeMillis()));
        dir.mkdirs();
        Thread t = new Thread(new Runnable() { @Override public void run() { record(); } }, "timeshift");
        t.setDaemon(true);
        t.start();
    }

    public void stop() {
        stopped = true;
        // The recorder removes the files itself when its last write is done.
    }

    /** Recordings left behind by an earlier run, listed at app start before a new one can begin. */
    public static Runnable sweep(Context c) {
        final File[] old = new File(c.getCacheDir(), "timeshift").listFiles();
        return new Runnable() { @Override public void run() { if (old != null) for (File f : old) clear(f); } };
    }

    private static void clear(File f) {
        File[] all = f.listFiles();
        if (all != null) for (File x : all) clear(x);
        f.delete();
    }

    private void record() {
        String list = url;
        long seen = -1;
        int errors = 0;
        boolean ready = false, gap = false;
        try {
            while (!stopped) {
                double wait = 2;
                try {
                    String[] base = new String[1];
                    HlsList page = HlsList.parse(new String(read(list, base), "UTF-8"), base[0]);
                    if (!page.variant.isEmpty() && page.segs.isEmpty()) { list = page.variant; continue; }
                    int n = page.segs.size();
                    // The provider restarted the channel and counts from the beginning again.
                    if (n > 0 && page.segs.get(n - 1).seq < seen - n) { seen = -1; gap = true; }
                    boolean tried = false, saved = false;
                    for (HlsList.Seg s : page.segs) {
                        if (stopped) return;
                        if (s.seq <= seen) continue;
                        if (seen >= 0 && s.seq > seen + 1) gap = true;
                        seen = s.seq;
                        tried = true;
                        if (!save(s, gap)) { gap = true; continue; }
                        gap = false;
                        saved = true;
                    }
                    if (tried && !saved) throw new IOException(Lang.t("no segments could be downloaded"));
                    if (!ready && seconds > 0) {
                        ready = true;
                        final long ms = (long) (seconds * 1000);
                        main.post(new Runnable() { @Override public void run() { if (!stopped) listener.ready(ms); } });
                    }
                    if (page.ended) return;
                    errors = 0;
                    wait = Math.max(1, page.target / 2);
                } catch (IOException | RuntimeException e) {
                    if (++errors >= (ready ? 10 : 2)) throw e;
                }
                Thread.sleep((long) (wait * 1000));
            }
        } catch (Exception e) {
            if (!stopped) main.post(new Runnable() { @Override public void run() { if (!stopped) listener.failed(); } });
        } finally {
            while (!stopped) try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
            clear(dir);
        }
    }

    /** How far behind the sender a channel is, in words, see HlsList.behind. Worker thread. */
    public static String behind(String url) throws IOException {
        String[] base = new String[1];
        HlsList page = HlsList.parse(new String(read(url, base), "UTF-8"), base[0]);
        if (!page.variant.isEmpty() && page.segs.isEmpty()) {
            page = HlsList.parse(new String(read(page.variant, base), "UTF-8"), base[0]);
        }
        return page.behind(System.currentTimeMillis());
    }

    /** False when the segment could not be fetched. */
    private boolean save(HlsList.Seg s, boolean gap) {
        File f = new File(dir, nextSeq + ".ts");
        for (int attempt = 0; attempt < 2 && !stopped; attempt++) {
            HttpURLConnection c = null;
            try {
                c = open(s.url);
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    byte[] buf = new byte[64 * 1024];
                    for (int n; (n = in.read(buf)) > 0 && !stopped; ) { out.write(buf, 0, n); s.bytes += n; }
                }
                add(s, f, gap);
                return true;
            } catch (IOException e) {
                s.bytes = 0;
                f.delete();
            } finally { if (c != null) c.disconnect(); }
        }
        return false;
    }

    private synchronized void add(HlsList.Seg s, File f, boolean gap) {
        s.seq = nextSeq++;
        s.url = Uri.fromFile(f).toString();
        s.gap |= gap;
        segs.add(s);
        bytes += s.bytes;
        seconds += s.sec;
        while (segs.size() > 10 && (bytes > MAX_BYTES || seconds > MAX_SEC || dir.getUsableSpace() < Util.KEEP_FREE)) {
            HlsList.Seg old = segs.remove(0);
            bytes -= old.bytes;
            seconds -= old.sec;
            if (segs.get(0).gap) gapsBefore++;
            new File(dir, old.seq + ".ts").delete();
        }
    }

    private synchronized byte[] playlist() throws IOException { return HlsList.write(segs, gapsBefore).getBytes("UTF-8"); }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = Http.connect(url, 10_000, 15_000, "User-Agent", "NPIPTV/1.0 (Android)");
        if (c.getResponseCode() / 100 != 2) {
            int code = c.getResponseCode();
            c.disconnect();
            throw new IOException("HTTP " + code);
        }
        return c;
    }

    private static byte[] read(String url, String[] finalUrl) throws IOException {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > 2_000_000) throw new IOException(Lang.t("not a playlist"));   // an endless .ts
            }
            finalUrl[0] = c.getURL().toString();
            return out.toByteArray();
        } finally { c.disconnect(); }
    }

    /** Reads the recording: the playlist from memory, the rest as usual. */
    public DataSource.Factory source(final Context c, final DataSource.Factory http) {
        return new DataSource.Factory() {
            @Override public DataSource createDataSource() { return new Source(new DefaultDataSource(c, http.createDataSource())); }
        };
    }

    private final class Source implements DataSource {
        private final DataSource usual;
        private DataSource open;

        Source(DataSource usual) { this.usual = usual; }

        @Override public void addTransferListener(TransferListener l) { usual.addTransferListener(l); }

        @Override public long open(DataSpec spec) throws IOException {
            open = URI.equals(spec.uri.toString()) ? new ByteArrayDataSource(playlist()) : usual;
            return open.open(spec);
        }

        @Override public int read(byte[] b, int off, int len) throws IOException { return open.read(b, off, len); }

        @Override public Uri getUri() { return open == null ? null : open.getUri(); }

        @Override public void close() throws IOException { if (open != null) open.close(); }
    }
}
