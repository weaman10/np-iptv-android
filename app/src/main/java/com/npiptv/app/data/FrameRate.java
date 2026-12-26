package com.npiptv.app.data;

import java.util.Arrays;

/** Frame rate of the picture, and the refresh rate that shows it without uneven steps. */
public final class FrameRate {
    private FrameRate() {}

    private static final float[] COMMON = {23.976f, 24, 25, 29.97f, 30, 48, 50, 59.94f, 60, 100, 119.88f, 120};

    /** The rate behind a run of frame times in microseconds, 0 = cannot tell. */
    public static float measure(long[] times) {
        long[] sorted = times.clone();
        Arrays.sort(sorted);   // B-frames may come out of order
        long[] steps = new long[sorted.length - 1];
        for (int i = 0; i < steps.length; i++) steps[i] = sorted[i + 1] - sorted[i];
        Arrays.sort(steps);
        long mid = steps[steps.length / 2];
        if (mid <= 0) return 0;
        // The average of the normal steps: time stamps in whole ms cannot tell 23.976 from 24 one by one.
        long sum = 0;
        int n = 0;
        for (long s : steps) if (Math.abs(s - mid) <= Math.max(1100, mid / 20)) { sum += s; n++; }
        float fps = n * 1_000_000f / sum, best = 0;
        for (float c : COMMON) if (Math.abs(c - fps) < Math.abs(best - fps)) best = c;
        return Math.abs(best - fps) / best < 0.02f ? best : 0;
    }

    /** Index of the best refresh rate for fps, -1 = keep the current one. */
    public static int pick(float fps, float[] rates, int current) {
        if (fps < 20) return -1;
        int best = -1;
        double bestCost = 0.5;
        for (int i = 0; i < rates.length; i++) {
            double times = rates[i] / fps;
            long whole = Math.round(times);
            if (whole < 1) continue;
            double off = Math.abs(times - whole) / whole;   // 0.001 = 24 shown at 23.976
            if (off > 0.005) continue;
            // Exact beats nearly, then the current one, then the lowest that is not flickering slowly.
            double cost = off * 10 + whole * 0.0001 - (i == current ? 0.001 : 0);
            if (cost < bestCost) { bestCost = cost; best = i; }
        }
        return best == current ? -1 : best;
    }
}
