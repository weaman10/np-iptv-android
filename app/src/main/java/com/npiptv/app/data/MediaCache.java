package com.npiptv.app.data;

import android.content.Context;

import com.npiptv.app.App;

import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheEvictor;
import androidx.media3.datasource.cache.CacheSpan;
import androidx.media3.datasource.cache.SimpleCache;

import java.io.File;
import java.util.TreeSet;

/**
 * Diskcache för video. ExoPlayers buffert ligger i RAM och stannar vid TV:ns minnestak
 * (särskilt vid 4K/hög bitrate). Under en paus fortsätter Prefetch att hämta till disk, och
 * spelaren läser därifrån efteråt. Under uppspelning skrivs inget till disk.
 *
 * SimpleCache får bara öppnas en gång per process och mapp, därför singleton. Går
 * något fel (skadad mapp, full disk) markeras cachen som misslyckad och appen spelar
 * som vanligt utan cache.
 */
public final class MediaCache {
    private static SimpleCache cache;
    private static boolean failed;
    private static long maxBytes;

    private MediaCache() {}

    private static File dir(Context c) {
        return new File(c.getApplicationContext().getCacheDir(), "media-cache");
    }

    /** Guards creation/release only; deleting one title's spans must not block a player. */
    private static final Object LOCK = new Object();

    /** The shared cache, or null if it could not be opened (then play without cache). */
    public static SimpleCache get(Context c) {
        synchronized (LOCK) {
            if (cache != null) return cache;
            if (failed) return null;
            try {
                Context app = c.getApplicationContext();
                long chosen = App.get().store.diskCacheBytes();
                long bytes = Util.videoRoom(chosen, 0, app.getCacheDir().getUsableSpace());
                if (bytes < 128L * 1024 * 1024) return null;   // almost full: play from the network only
                cache = new SimpleCache(dir(app), new Room(app.getCacheDir(), chosen),
                        new StandaloneDatabaseProvider(app));
                maxBytes = bytes;
            } catch (Throwable t) {
                cache = null;
                failed = true;
            }
            return cache;
        }
    }

    /** Oldest first, as LeastRecentlyUsedCacheEvictor, but the limit follows the free space of the device. */
    private static final class Room implements CacheEvictor {
        private final File disk;
        private final long chosen;
        private final TreeSet<CacheSpan> spans = new TreeSet<>((a, b) ->
                a.lastTouchTimestamp != b.lastTouchTimestamp ? Long.compare(a.lastTouchTimestamp, b.lastTouchTimestamp) : a.compareTo(b));
        private long used;

        Room(File disk, long chosen) { this.disk = disk; this.chosen = chosen; }

        @Override public boolean requiresCacheSpanTouches() { return true; }
        @Override public void onCacheInitialized() {}
        @Override public void onStartFile(Cache cache, String key, long position, long length) { evict(cache, Math.max(0, length)); }
        @Override public void onSpanAdded(Cache cache, CacheSpan span) {
            spans.add(span);
            used += span.length;
            evict(cache, 0);
        }
        @Override public void onSpanRemoved(Cache cache, CacheSpan span) {
            spans.remove(span);
            used -= span.length;
        }
        @Override public void onSpanTouched(Cache cache, CacheSpan old, CacheSpan now) {
            onSpanRemoved(cache, old);
            onSpanAdded(cache, now);
        }

        private void evict(Cache cache, long coming) {
            long room = Util.videoRoom(chosen, used, disk.getUsableSpace());
            while (used + coming > room && !spans.isEmpty()) cache.removeSpan(spans.first());
        }
    }

    /**
     * At app start: what an earlier run left behind (the app was closed in the middle of a film).
     * Called on a worker thread, before anything has been played.
     */
    public static void sweep(Context c) {
        synchronized (LOCK) { if (cache == null) deleteRecursive(dir(c)); }
    }

    /** Wraps the upstream factory with the disk cache; returns upstream unchanged if no cache. */
    public static DataSource.Factory wrap(Context c, DataSource.Factory upstream) {
        SimpleCache sc = get(c);
        if (sc == null) return upstream;
        return new DetachableDataSource.Factory(new CacheDataSource.Factory()
                .setCache(sc)
                .setUpstreamDataSourceFactory(upstream)
                // The player only reads here; Prefetch writes, during a pause. Writing everything that is played
                // gave no lead and made the network wait for the slow storage of a TV.
                .setCacheWriteDataSinkFactory(null)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR));
    }

    /**
     * Closes the player's idle connection while paused (see DetachableDataSource): releases the
     * cache lock beyond the RAM buffer so Prefetch can write there, and avoids resuming on a
     * connection the server dropped during the pause. Worker thread only.
     *
     * @return the byte offset where the player's buffer for {@code url} ends, or -1 if unknown.
     */
    public static long detachPlayerSources(String url) {
        return DetachableDataSource.detachAll(url, 2000);
    }

    /**
     * Media time that lies on disk right after the player's RAM buffer (contiguous), in ms.
     * This is the real figure, read from the cache index - not Prefetch's own progress - so it
     * also shows whether the player consumes the disk part after Play. -1 if unknown.
     * May block briefly on the cache monitor: call from a worker thread.
     */
    public static long diskAheadMs(String url, long durationMs, long bufferedPosMs) {
        SimpleCache sc;
        synchronized (LOCK) { sc = cache; }
        if (sc == null || url == null || url.isEmpty()) return -1;
        long head = DetachableDataSource.readHead(url);
        if (head < 0) return -1;
        try {
            long len = androidx.media3.datasource.cache.ContentMetadata.getContentLength(
                    sc.getContentMetadata(url));
            double bpm;
            if (len > 0 && durationMs > 0) bpm = (double) len / durationMs;
            else if (head > 0 && bufferedPosMs > 0) bpm = (double) head / bufferedPosMs;
            else return -1;
            long bytes = sc.getCachedLength(url, head, Long.MAX_VALUE);
            return bytes > 0 ? (long) (bytes / bpm) : 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Removes everything cached for one URL (key = URL, as CacheDataSource uses).
     * Runs without the creation lock: the caller deletes on a worker thread, and a
     * player starting at the same moment must not wait for gigabytes to be deleted.
     */
    public static void removeUrl(Context c, String url) {
        if (url == null || url.isEmpty()) return;
        SimpleCache sc;
        synchronized (LOCK) { sc = cache; }
        if (sc == null) return;
        try { sc.removeResource(url); } catch (Throwable ignored) {}
    }

    /** Bytes currently used on disk (0 without cache). */
    public static long space() {
        SimpleCache sc;
        synchronized (LOCK) { sc = cache; }
        try {
            return sc == null ? 0 : sc.getCacheSpace();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** The ceiling the cache was created with (0 until it has been opened). */
    public static long maxBytes() {
        synchronized (LOCK) { return maxBytes; }
    }

    /** Closes and deletes the cache. Only call when no player is using it. */
    public static void clear(Context c) {
        synchronized (LOCK) {
            releaseLocked();
            deleteRecursive(dir(c));
            failed = false;
        }
    }

    /** Closes the cache without deleting it. */
    public static void release() {
        synchronized (LOCK) { releaseLocked(); }
    }

    private static void releaseLocked() {
        if (cache != null) {
            try { cache.release(); } catch (Throwable ignored) {}
        }
        cache = null;
        maxBytes = 0;
    }

    private static void deleteRecursive(File f) {
        try {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
            f.delete();
        } catch (Throwable ignored) {}
    }
}
