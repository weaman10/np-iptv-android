package com.npiptv.app.data;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Live progress of a catalogue download/import. Written by the source thread,
 * read by the UI so the TV can show what is happening instead of a frozen
 * "Laddar…".
 */
public final class CatalogProgress {
    private CatalogProgress() {}

    /** "live", "movies", "series", or "all" for a playlist (one file with everything). */
    public static volatile String kind = "";
    public static volatile long startedAt;
    public static volatile int rows;
    public static volatile boolean running;
    /** The download is read; what is left is putting it in order. */
    public static volatile boolean saving;
    /** Films and series found so far in a playlist; rows holds the channels. */
    public static volatile int movies, series;

    private static volatile Thread owner;
    /** Bytes (or rows, while saving) done and in all; total 0 = unknown, -1 = several downloads. */
    private static volatile long done, total, phaseAt;

    public static void start(String k) {
        kind = k == null ? "" : k;
        startedAt = phaseAt = System.currentTimeMillis();
        rows = movies = series = 0;
        done = total = 0;
        saving = false;
        owner = Thread.currentThread();
        running = true;
    }

    public static void step(int r) { rows = r; }

    public static void finish() { running = false; owner = null; }

    /** The second half of a playlist: {@code count} rows go to the database. */
    public static void save(int count) {
        done = 0;
        total = count;
        phaseAt = System.currentTimeMillis();
        saving = true;
    }

    public static void saved(int count) { done += count; }

    /** Counts what the importing thread reads; other downloads pass through untouched. */
    static InputStream count(InputStream in, long length) {
        if (!running || Thread.currentThread() != owner) return in;
        // The panel may answer group by group instead: then no single length says how much is left.
        total = total == 0 && length > 0 ? length : -1;
        done = 0;
        return new FilterInputStream(in) {
            @Override public int read() throws IOException {
                int b = super.read();
                if (b >= 0) done++;
                return b;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                if (n > 0) done += n;
                return n;
            }
        };
    }

    /** 0..1, or -1 when nobody knows. lastRows = size of the previous import of this kind. */
    public static double fraction(int lastRows) {
        if (!running) return -1;
        if (total > 0) return Math.min(1, done / (double) total);
        return lastRows > 0 ? Math.min(0.99, rows / (double) lastRows) : -1;
    }

    /** Seconds left at the speed so far; 0 = not known yet. */
    public static long etaSeconds(int lastRows) {
        return eta(fraction(lastRows), System.currentTimeMillis() - phaseAt);
    }

    static long eta(double fraction, long elapsedMs) {
        if (fraction < 0.02 || fraction >= 1 || elapsedMs < 800) return 0;
        return Math.max(1, Math.round(elapsedMs * (1 - fraction) / fraction / 1000));
    }
}
