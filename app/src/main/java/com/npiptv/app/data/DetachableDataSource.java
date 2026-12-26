package com.npiptv.app.data;

import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Wraps the player's (cache) DataSource so its connection can be closed while the player is
 * paused, and reopened transparently at the same byte offset on the next read.
 *
 * Why: when the RAM buffer is full, ExoPlayer's progressive loader blocks with its DataSource
 * still OPEN. For a CacheDataSource that means (1) an idle HTTP connection that the server
 * (or a NAT) has usually dropped after a long pause, so the first read after Play hangs up to
 * the read timeout before a retry, and (2) a cache lock on the open-ended hole
 * [write head, end of file), so Prefetch cannot write anything beyond the RAM buffer.
 * Detaching while paused releases both; the reopen then goes through CacheDataSource again,
 * which reads the prefetched spans from disk and only opens a fresh HTTP request after them.
 *
 * Thread safety: open/read/close run on the loader thread under {@link #lock}. detach() runs
 * on another thread and only acts if it gets the lock, i.e. never in the middle of a read.
 */
public final class DetachableDataSource implements DataSource {

    public static final class Factory implements DataSource.Factory {
        private final DataSource.Factory inner;

        public Factory(DataSource.Factory inner) { this.inner = inner; }

        @Override public DataSource createDataSource() {
            DetachableDataSource ds = new DetachableDataSource(inner);
            register(ds);
            return ds;
        }
    }

    private static final List<WeakReference<DetachableDataSource>> LIVE =
            Collections.synchronizedList(new ArrayList<>());

    private static void register(DetachableDataSource ds) {
        synchronized (LIVE) {
            for (int i = LIVE.size() - 1; i >= 0; i--) {
                if (LIVE.get(i).get() == null) LIVE.remove(i);
            }
            LIVE.add(new WeakReference<>(ds));
        }
    }

    /**
     * Closes the connection of every open, currently idle player source. Call from a worker
     * thread (waits up to waitMs per source for a read in progress).
     *
     * @return the highest byte offset the player has read up to (= the end of its RAM buffer)
     *     among detached sources whose URI equals {@code uri}, or -1 if none matched.
     */
    public static long detachAll(@Nullable String uri, long waitMs) {
        List<DetachableDataSource> list = new ArrayList<>();
        synchronized (LIVE) {
            for (WeakReference<DetachableDataSource> r : LIVE) {
                DetachableDataSource ds = r.get();
                if (ds != null) list.add(ds);
            }
        }
        long head = -1;
        for (DetachableDataSource ds : list) {
            long p = ds.detach(waitMs);
            if (p >= 0 && uri != null && uri.equals(ds.specUri)) head = Math.max(head, p);
        }
        return head;
    }

    /**
     * Byte offset the player's loader has read up to for {@code uri} (the end of its RAM buffer),
     * or -1 if no open source reads that URI. Lock-free; for status display.
     */
    public static long readHead(@Nullable String uri) {
        if (uri == null) return -1;
        long head = -1;
        synchronized (LIVE) {
            for (WeakReference<DetachableDataSource> r : LIVE) {
                DetachableDataSource ds = r.get();
                if (ds != null && ds.open && uri.equals(ds.specUri)) head = Math.max(head, ds.position);
            }
        }
        return head;
    }

    private final DataSource.Factory innerFactory;
    private final List<TransferListener> listeners = new ArrayList<>();
    private DataSource inner;
    private final ReentrantLock lock = new ReentrantLock();
    @Nullable private DataSpec spec;
    @Nullable private volatile String specUri;
    private volatile long position;
    private long remaining = C.LENGTH_UNSET;
    private volatile boolean open;      // between open() and close() as the player sees it
    private boolean detached;  // inner closed by detach(); reopen on next read
    @Nullable private Uri uri;
    private Map<String, List<String>> headers = Collections.emptyMap();

    private DetachableDataSource(DataSource.Factory innerFactory) {
        this.innerFactory = innerFactory;
        this.inner = innerFactory.createDataSource();
    }

    @Override public void addTransferListener(TransferListener l) {
        listeners.add(l);
        inner.addTransferListener(l);
    }

    @Override public long open(DataSpec dataSpec) throws IOException {
        lock.lock();
        try {
            spec = dataSpec;
            specUri = dataSpec.uri.toString();
            position = dataSpec.position;
            detached = false;
            long len = inner.open(dataSpec);
            open = true;
            remaining = dataSpec.length != C.LENGTH_UNSET ? dataSpec.length : len;
            uri = inner.getUri();
            headers = inner.getResponseHeaders();
            return len;
        } finally {
            lock.unlock();
        }
    }

    @Override public int read(byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) return 0;
        lock.lock();
        try {
            if (remaining == 0) return C.RESULT_END_OF_INPUT;
            if (detached) reopen();
            int n = inner.read(buffer, offset, length);
            if (n > 0) {
                position += n;
                if (remaining != C.LENGTH_UNSET) remaining -= n;
            }
            return n;
        } finally {
            lock.unlock();
        }
    }

    private void reopen() throws IOException {
        DataSpec s = spec;
        if (s == null) throw new IOException("DetachableDataSource: no DataSpec to reopen");
        DataSpec next = s.buildUpon().setPosition(position).setLength(remaining).build();
        // A fresh CacheDataSource: the old one may carry state from before the pause
        // (seenCacheError with FLAG_IGNORE_CACHE_ON_ERROR would make it skip the disk cache
        // for good, i.e. never read what Prefetch wrote).
        DataSource fresh = innerFactory.createDataSource();
        for (TransferListener l : listeners) fresh.addTransferListener(l);
        inner = fresh;
        inner.open(next);
        detached = false;
        Uri u = inner.getUri();
        if (u != null) uri = u;
    }

    /**
     * Closes the inner source if idle; the next read() reopens it at the same offset.
     * Returns the current byte offset if the source is (now) detached, else -1.
     */
    long detach(long waitMs) {
        boolean got;
        try {
            got = lock.tryLock(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
        if (!got) return -1;
        try {
            if (!open || remaining == 0) return -1;
            if (!detached) {
                detached = true;
                try { inner.close(); } catch (Throwable ignored) {}
            }
            return position;
        } finally {
            lock.unlock();
        }
    }

    @Nullable @Override public Uri getUri() { return uri; }

    @Override public Map<String, List<String>> getResponseHeaders() { return headers; }

    @Override public void close() throws IOException {
        lock.lock();
        try {
            open = false;
            detached = false;
            spec = null;
            // Always: also after a failed open()/reopen() (DataSource contract); closing an
            // already closed CacheDataSource/HttpDataSource is a no-op.
            inner.close();
        } finally {
            lock.unlock();
        }
    }
}
