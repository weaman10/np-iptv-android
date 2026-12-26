package com.npiptv.app.data;

import android.content.Context;
import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheWriter;
import androidx.media3.datasource.cache.SimpleCache;

import java.io.InterruptedIOException;
import java.net.HttpURLConnection;

/**
 * Downloads a movie/episode forward into the disk cache while the player is paused, so the
 * buffer is not limited by the RAM ceiling.
 *
 * Flow:
 * 1. Detach the paused player's source (DetachableDataSource): closes its idle HTTP connection
 *    and releases its cache lock on [end of RAM buffer, EOF); returns that exact byte offset.
 * 2. Download from that offset with a CacheWriter over a CacheDataSource whose key is the URL,
 *    the same key the player uses, so the player reads these spans from disk after Play.
 * 3. Network errors (a server that still counts the player's just-closed connection and answers
 *    403, a dropped connection, a timeout) are retried with backoff; CacheWriter skips what is
 *    already cached, so a retry continues where the previous attempt stopped.
 *
 * Bytes <-> time: file size / duration when the size is known (HEAD), else the player's own
 * ratio (bytes read / buffered position), else the format bitrate (often a guess).
 *
 * Only one download runs at a time (static current): start() cancels and joins the previous one.
 * Never throws.
 */
public final class Prefetch {
    public interface Listener { void onProgress(long doneMs, long wantMs, boolean done); }

    private static final long MARGIN_BYTES = 1024L * 1024;
    private static final long MIN_TARGET = 8L * 1024 * 1024;
    private static final long MAX_TARGET = 4L * 1024 * 1024 * 1024;
    private static final long CLAMP_FLOOR = 64L * 1024 * 1024;
    /** Waits before attempt 2..n after a network error (ms). */
    private static final long[] RETRY_WAIT_MS = {1500, 3000, 5000, 8000, 12000, 15000};

    private static Prefetch current;
    private static Thread currentThread;

    private final long wantMs;
    private final long bitrateBps;
    private final long positionMs;
    private final long bufferedMs;
    private final long durationMs;
    private final Listener listener;
    private volatile long targetBytes = Long.MAX_VALUE;
    private volatile long contentLength;
    private volatile CacheWriter writer;
    private volatile boolean cancelled;
    private volatile boolean reachedTarget;
    private volatile boolean done;
    private volatile boolean errored;
    private volatile boolean retrying;
    private volatile long cachedBytes;
    private volatile Thread thread;
    /** Byte offset where this download starts (end of the player's RAM buffer when known). */
    private volatile long startBytes = -1;
    /** Bytes per millisecond of media; 0 until known. */
    private volatile double bytesPerMs;

    private Prefetch(long positionMs, long bufferedMs, long wantMs, long bitrateBps, long durationMs,
                     Listener l) {
        this.positionMs = Math.max(0, positionMs);
        this.bufferedMs = Math.max(this.positionMs, bufferedMs);
        this.wantMs = wantMs;
        this.bitrateBps = Math.max(1, bitrateBps);
        this.durationMs = Math.max(0, durationMs);
        this.listener = l;
    }

    /**
     * @param positionMs playback position
     * @param bufferedMs player.getBufferedPosition() (end of the RAM buffer, in media time)
     * @return null if there is no cache or no url (the app then plays without cache)
     */
    public static synchronized Prefetch start(Context c, String url, long positionMs, long bufferedMs,
                                              long wantMs, long bitrateBps, long durationMs,
                                              Listener l) {
        if (c == null || url == null || url.isEmpty()) return null;
        final SimpleCache cache = MediaCache.get(c);
        if (cache == null) return null;
        // One download at a time. The wait happens on the worker thread: start() is
        // called from the 1-second UI tick and must never block the main thread.
        final Prefetch prev = current;
        final Thread prevThread = currentThread;
        final Prefetch p = new Prefetch(positionMs, bufferedMs, wantMs, bitrateBps, durationMs, l);
        Thread th = new Thread(() -> {
            if (prev != null) prev.cancel();
            if (prevThread != null) {
                try { prevThread.join(3000); } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            p.run(cache, url);
        }, "np-prefetch");
        th.setDaemon(true);
        current = p;
        currentThread = th;
        th.start();
        return p;
    }

    private void run(SimpleCache cache, String url) {
        thread = Thread.currentThread();
        try {
            // The paused player still holds its HTTP connection and a cache lock on everything
            // after its RAM buffer; without releasing them the writer below would block there.
            long head = MediaCache.detachPlayerSources(url);
            if (cancelled) return;
            long len = headLength(url);
            contentLength = len;
            if (cancelled) return;

            double bpm;
            if (len > 0 && durationMs > 0) bpm = (double) len / durationMs;
            else if (head > 0 && bufferedMs > 0) bpm = (double) head / bufferedMs;
            else bpm = bitrateBps / 8000.0;
            bytesPerMs = bpm;

            // Start exactly where the player's RAM buffer ends: everything before it is already
            // on disk (the player's CacheDataSource wrote it while loading). An estimate past that
            // point would leave a hole the player must fetch over the network right at the
            // RAM -> disk hand-over.
            long positionBytes = head > 0 ? head
                    : Math.max(0, (long) (positionMs * bpm) - MARGIN_BYTES);
            startBytes = positionBytes;

            long endBytes = (long) ((positionMs + wantMs) * bpm);
            if (len > 0) endBytes = Math.min(endBytes, len);
            long wanted = Math.max(MIN_TARGET, Math.min(MAX_TARGET, endBytes - positionBytes));
            // The LRU evictor removes other titles first (least recently used), so the limit is
            // the cache size, not its free space: an old, full cache must not shrink this to a
            // few seconds. Stay below the ceiling so this title's own newest spans survive.
            long clamp = Math.max(CLAMP_FLOOR, (long) (MediaCache.maxBytes() * 0.6));
            targetBytes = Math.min(wanted, clamp);

            DefaultHttpDataSource.Factory upstream = new DefaultHttpDataSource.Factory()
                    .setUserAgent("NPIPTV/1.0 (Android)")
                    .setConnectTimeoutMs(15000)
                    .setReadTimeoutMs(20000)
                    .setAllowCrossProtocolRedirects(true);
            CacheDataSource.Factory dsf = new CacheDataSource.Factory()
                    .setCache(cache)
                    .setUpstreamDataSourceFactory(upstream);
            DataSpec spec = new DataSpec.Builder()
                    .setUri(Uri.parse(url))
                    .setPosition(positionBytes)
                    .setLength(C.LENGTH_UNSET)
                    .build();

            for (int attempt = 0; ; attempt++) {
                if (cancelled) return;
                CacheWriter w = new CacheWriter(dsf.createDataSourceForDownloading(), spec, null,
                        (requestLength, bytesCached, newBytesCached) -> {
                            cachedBytes = bytesCached;
                            retrying = false;
                            try { check(); } catch (Throwable ignored) {}
                            Listener cb = listener;
                            if (cb != null && !cancelled) {
                                try { cb.onProgress(doneMs(), wantMs, done); } catch (Throwable ignored) {}
                            }
                        });
                writer = w;
                if (cancelled) return;
                try {
                    w.cache();
                    return; // end of file reached
                } catch (Throwable t) {
                    if (reachedTarget || cancelled) return;
                    if (attempt >= RETRY_WAIT_MS.length) throw t;
                    retrying = true;
                    try {
                        Thread.sleep(RETRY_WAIT_MS[attempt]);
                    } catch (InterruptedException e) {
                        return; // cancel()
                    }
                }
            }
        } catch (Throwable t) {
            // check()/cancel() surfaces as InterruptedIOException: not an error then.
            if (!reachedTarget && !cancelled && !(t instanceof InterruptedIOException && cancelled)) {
                errored = true;
            }
        } finally {
            done = true;
            retrying = false;
            Listener cb = listener;
            if (cb != null && !cancelled) {
                try { cb.onProgress(doneMs(), wantMs, true); } catch (Throwable ignored) {}
            }
        }
    }

    /** File size from a HEAD request, 0 if unknown or on any error. */
    private static long headLength(String url) {
        HttpURLConnection conn = null;
        try {
            conn = Net.open(url);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod("HEAD");
            conn.setRequestProperty("User-Agent", "NPIPTV/1.0 (Android)");
            long n = conn.getContentLengthLong();
            return n > 0 ? n : 0;
        } catch (Throwable t) {
            return 0;
        } finally {
            if (conn != null) { try { conn.disconnect(); } catch (Throwable ignored) {} }
        }
    }

    /** Stops the download once the target is reached. Cheap; also called from the progress callback. */
    public void check() {
        if (!done && !cancelled && cachedBytes >= targetBytes) {
            reachedTarget = true; // before cancel(): the resulting InterruptedIOException is not a failure
            CacheWriter w = writer;
            if (w != null) w.cancel();
        }
    }

    public void cancel() {
        cancelled = true;
        CacheWriter w = writer;
        if (w != null) {
            try { w.cancel(); } catch (Throwable ignored) {}
        }
        // CacheWriter.cancel() only sets a flag; a writer waiting for a cache lock
        // (startReadWrite -> Object.wait) or a retry backoff would never see it.
        Thread t = thread;
        if (t != null && t != Thread.currentThread()) {
            try { t.interrupt(); } catch (Throwable ignored) {}
        }
    }

    /** True when finished: target reached, end of file, or stopped by an error. */
    public boolean isDone() { return done || cancelled; }

    /** Finished without reaching the target, not cancelled by the user (full disk, network, ...). */
    public boolean isFailed() { return done && errored && !reachedTarget && !cancelled; }

    /** Waiting to retry after a network error (e.g. the server still counted the old connection). */
    public boolean isRetrying() { return retrying && !done; }

    /** Media time covered ahead of the playback position (RAM buffer + what is on disk). */
    public long doneMs() {
        double bpm = bytesPerMs;
        long start = startBytes;
        if (bpm <= 0 || start < 0) return 0;
        return Math.max(0, (long) ((start + cachedBytes) / bpm) - positionMs);
    }

    public long wantMs() { return wantMs; }
}
