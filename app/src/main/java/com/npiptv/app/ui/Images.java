package com.npiptv.app.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;

import com.npiptv.app.App;
import com.npiptv.app.data.Http;
import com.npiptv.app.data.Store;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Async image loader with a memory cache and a disk cache.
 *
 * Every bitmap is decoded at the size the view actually needs (RGB_565), not at
 * "720 px whatever". On a TV that is the difference between ~20 cached logos
 * and a few hundred, and it cuts decode time and GC pressure while scrolling.
 */
public final class Images {
    private Images() {}

    /** Decode target when the caller does not know its size. */
    private static final int DEFAULT_TARGET_PX = 512;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Set<String> LOADING = new HashSet<>();
    /** Views waiting for an image that is already being fetched. */
    private static final Map<String, List<Waiter>> WAITING = new HashMap<>();

    private static final class Waiter {
        final ImageView view;
        final Runnable onLoaded;
        Waiter(ImageView view, Runnable onLoaded) { this.view = view; this.onLoaded = onLoaded; }
    }

    private static final LruCache<String, Bitmap> CACHE;

    static {
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        CACHE = new LruCache<String, Bitmap>(App.smallMemory ? Math.min(maxKb / 8, 24 * 1024) : maxKb / 8) {
            @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount() / 1024; }
        };
    }

    /** The system is short of memory: the pictures are read again from disk when needed. */
    public static void trim() { CACHE.evictAll(); }

    public static void clear() {
        CACHE.evictAll();
        try {
            java.io.File dir = new java.io.File(App.get().getCacheDir(), "images");
            java.io.File[] files = dir.listFiles();
            if (files != null) for (java.io.File f : files) f.delete();
        } catch (Exception ignored) {}
    }

    /** Disk cache ceiling; the oldest files go first when it is exceeded. */
    private static final long DISK_MAX_BYTES = 150L * 1024 * 1024;
    /** Files larger than this are never read back into memory. */
    private static final long READ_MAX_BYTES = 4L * 1024 * 1024;
    private static boolean swept;

    /**
     * Trims cacheDir/images to DISK_MAX_BYTES by deleting the least recently
     * modified files. Runs at most once per app start; blocking, so call it from
     * a worker thread.
     */
    public static void sweepDiskOnce() {
        synchronized (Images.class) {
            if (swept) return;
            swept = true;
        }
        sweepDisk();
    }

    private static final java.util.concurrent.atomic.AtomicBoolean SWEEPING =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicInteger WRITES =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final long FRESH_MS = 60_000L;

    private static final class Entry {
        final java.io.File file;
        final long modified, size;
        Entry(java.io.File f) { file = f; modified = f.lastModified(); size = f.length(); }
    }

    /** One trim pass; never runs concurrently with itself. */
    private static void sweepDisk() {
        if (!SWEEPING.compareAndSet(false, true)) return;
        try {
            java.io.File dir = new java.io.File(App.get().getCacheDir(), "images");
            java.io.File[] files = dir.listFiles();
            if (files == null) return;
            // Snapshot size and mtime first: sorting on live lastModified() calls can
            // violate the comparator contract when files change underneath it.
            List<Entry> entries = new ArrayList<>(files.length);
            long total = 0;
            for (java.io.File f : files) {
                Entry e = new Entry(f);
                entries.add(e);
                total += e.size;
            }
            if (total <= DISK_MAX_BYTES) return;
            java.util.Collections.sort(entries, new java.util.Comparator<Entry>() {
                @Override public int compare(Entry a, Entry b) {
                    return a.modified < b.modified ? -1 : (a.modified == b.modified ? 0 : 1);
                }
            });
            long cutoff = System.currentTimeMillis() - FRESH_MS;
            for (Entry e : entries) {
                if (total <= DISK_MAX_BYTES) break;
                if (e.modified > cutoff) continue;   // just written: keep
                if (e.file.delete()) total -= e.size;
            }
        } catch (Exception ignored) {
        } finally {
            SWEEPING.set(false);
        }
    }

    /** Called after each disk write: sweeps at most every 100th write, off the caller's thread. */
    private static void maybeSweepAfterWrite() {
        if (WRITES.incrementAndGet() % 100 != 0) return;
        POOL.execute(new Runnable() {
            @Override public void run() { sweepDisk(); }
        });
    }

    private static java.io.File diskFile(String url) {
        java.io.File dir = new java.io.File(App.get().getCacheDir(), "images");
        if (!dir.exists()) dir.mkdirs();
        return new java.io.File(dir, Store.sha256(url) + ".img");
    }

    public static void load(final ImageView iv, final String url, final Runnable onLoaded) {
        load(iv, url, DEFAULT_TARGET_PX, onLoaded);
    }

    /**
     * @param targetPx largest edge the bitmap is needed at, in pixels. Smaller
     *                 values keep the memory cache small and scrolling smooth.
     */
    public static void load(final ImageView iv, final String url, final int targetPx,
                            final Runnable onLoaded) {
        if (iv == null) return;
        final String key = cacheKey(url);
        if (!key.equals(iv.getTag())) iv.setImageDrawable(null);
        iv.setTag(key);
        if (key.isEmpty()) {
            iv.setImageDrawable(null);
            return;
        }
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            iv.setImageBitmap(cached);
            if (onLoaded != null) onLoaded.run();
            return;
        }

        final int target = Math.max(96, targetPx);
        synchronized (LOADING) {
            // A grid scrolls past the same logo several times: never start a
            // second download while the first one is still running. The extra
            // views are queued and get the bitmap when the fetch completes.
            if (!LOADING.add(key)) {
                List<Waiter> waiters = WAITING.get(key);
                if (waiters == null) { waiters = new ArrayList<>(2); WAITING.put(key, waiters); }
                waiters.add(new Waiter(iv, onLoaded));
                return;
            }
        }
        POOL.execute(new Runnable() {
            @Override public void run() {
                synchronized (LOADING) {
                    // Scrolled past before its turn: let the visible rows go first.
                    if (!key.equals(iv.getTag()) && !WAITING.containsKey(key)) { LOADING.remove(key); return; }
                }
                Bitmap bmp = null;
                try {
                    byte[] data = readDisk(url);
                    boolean fresh = data == null;
                    if (fresh) data = Http.bytes(url, 15000);
                    bmp = decode(data, target);
                    if (fresh && bmp != null) writeDisk(url, data);   // not an error page
                } catch (Exception ignored) {
                }
                final Bitmap result = bmp;
                if (result != null) CACHE.put(key, result);
                final List<Waiter> waiters;
                synchronized (LOADING) { LOADING.remove(key); waiters = WAITING.remove(key); }
                // Not iv.post(): that never runs when the view has left the screen.
                App.get().ui(new Runnable() {
                    @Override public void run() {
                        apply(iv, key, result, onLoaded);
                        if (waiters != null) for (Waiter w : waiters) apply(w.view, key, result, w.onLoaded);
                    }
                });
            }
        });
    }

    private static void apply(ImageView v, String key, Bitmap bmp, Runnable onLoaded) {
        if (bmp == null) return;
        if (!key.equals(v.getTag())) return;
        v.setImageBitmap(bmp);
        if (onLoaded != null) onLoaded.run();
    }

    private static String cacheKey(String url) {
        return url == null ? "" : url.trim();
    }

    private static byte[] readDisk(String url) {
        try {
            java.io.File f = diskFile(url);
            if (!f.exists() || f.length() <= 0 || f.length() > READ_MAX_BYTES) return null;
            byte[] data = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                int off = 0, n;
                while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
            } finally {
                in.close();
            }
            return data;
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeDisk(String url, byte[] data) {
        if (data == null || data.length == 0) return;
        try {
            java.io.File f = diskFile(url);
            java.io.File tmp = new java.io.File(f.getAbsolutePath() + ".tmp");
            java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
            try { out.write(data); } finally { out.close(); }
            if (f.exists()) f.delete();
            if (!tmp.renameTo(f)) tmp.delete();
            maybeSweepAfterWrite();
        } catch (Exception ignored) {}
    }

    /**
     * True when the encoded image carries transparency. Logos are usually
     * transparent PNGs and must stay 32-bit; a JPEG poster is opaque and can
     * safely be decoded as 16-bit, which halves its memory footprint.
     */
    private static boolean hasAlpha(byte[] d) {
        if (d == null || d.length < 26) return true;
        // PNG: signature, then IHDR colour type at offset 25 (4 or 6 = alpha).
        if ((d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') {
            int type = d[25] & 0xFF;
            return type == 4 || type == 6;
        }
        // GIF and WebP may be transparent: keep 32-bit.
        if (d[0] == 'G' && d[1] == 'I' && d[2] == 'F') return true;
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F') return true;
        // JPEG and anything unknown: opaque is the safe default for photos.
        return d[0] != (byte) 0xFF || d[1] != (byte) 0xD8;
    }

    /** Decode at most targetPx on the long edge. */
    private static Bitmap decode(byte[] data, int targetPx) {
        if (data == null || data.length == 0) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        int sample = 1;
        int max = Math.max(bounds.outWidth, bounds.outHeight);
        while (max / (sample * 2) >= targetPx) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = hasAlpha(data)
                ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        try {
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Throwable t) {
            return null;
        }
    }
}
