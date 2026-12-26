package com.npiptv.app.data;

/**
 * Less delay in a live match: everything that is buffered is time behind the stream, so play a
 * little faster (same pitch) until only a small reserve is left. A stall makes the reserve bigger.
 */
public final class CatchUp {
    /** Segments arrive in lumps, so the lowest level of the last seconds is what counts. */
    private final long[] seen = new long[12];
    private int n;
    private long keep = 3000;
    private float speed = 1f;

    /** Once a second with the buffered ms; returns the playback speed. */
    public float tick(long buffered) {
        seen[n++ % seen.length] = buffered;
        if (n < seen.length) return speed = 1f;
        long low = Long.MAX_VALUE;
        for (long v : seen) low = Math.min(low, v);
        if (low > keep + 8000) speed = 1.1f;
        else if (low > keep + 1500) speed = 1.05f;
        else if (low <= keep) speed = 1f;
        return speed;
    }

    public void stalled() {
        keep = Math.min(keep + 2000, 12_000);
        n = 0;
        speed = 1f;
    }
}
