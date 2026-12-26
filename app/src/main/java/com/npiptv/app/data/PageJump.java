package com.npiptv.app.data;

/** Target row for one screen-page jump in a vertical list. */
public final class PageJump {
    private PageJump() {}

    public static int pageSize(int firstVisible, int lastVisible, int count) {
        if (count <= 0) return 0;
        if (firstVisible < 0 || lastVisible < firstVisible) return 1;
        int n = lastVisible - firstVisible + 1;
        return Math.max(1, Math.min(count, n));
    }

    public static int target(int current, int count, int page, boolean up) {
        if (count <= 0) return -1;
        int cur = Math.max(0, Math.min(count - 1, current));
        int step = Math.max(1, page);
        int t = up ? cur - step : cur + step;
        return Math.max(0, Math.min(count - 1, t));
    }
}
