package com.npiptv.app.data;

import android.content.Context;

import java.io.File;

/**
 * Files that earlier runs and versions left behind. Only what the app can fetch again:
 * accounts, favourites, history and settings are never in these places.
 */
public final class Leftovers {
    private static final long DAY = 24 * 3600_000L;

    private Leftovers() {}

    /** Worker thread, at app start. */
    public static void sweep(Context c, long now) {
        File cache = c.getCacheDir();
        for (String dir : new String[]{"", "xtream", "m3u", "update"}) {
            File[] files = new File(cache, dir).listFiles();
            if (files != null) for (File f : files) {
                if (f.isFile() && old(dir, f.getName(), now - f.lastModified())) f.delete();
            }
        }
        // Old versions kept a copy of the channel list for the channel test.
        File[] files = c.getFilesDir().listFiles();
        if (files != null) for (File f : files) if (f.getName().startsWith("health_ch_") && f.getName().contains(".tsv")) f.delete();
    }

    static boolean old(String dir, String name, long age) {
        boolean today = "update".equals(dir) || name.startsWith("football_") || name.startsWith("hits_");
        return age > (today ? 2 : 14) * DAY;
    }
}
