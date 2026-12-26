package com.npiptv.app.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.npiptv.app.App;

/**
 * Warms the movie and series catalogues shortly after the app starts, one after
 * the other. Everything streams straight into SQLite in batches, so the extra
 * cost is disk + one network fetch per 24 h, not RAM. It never runs during
 * playback, during a channel test, or when the user switched it off.
 */
public final class CatalogWarmup {
    private CatalogWarmup() {}

    private static final Handler h = new Handler(Looper.getMainLooper());
    private static boolean scheduled;

    /** Call once per app session, after the main shell is visible. */
    public static void schedule(Context c) {
        if (scheduled) return;
        scheduled = true;
        final Context app = c.getApplicationContext();
        // One image-cache sweep per app start, off the UI thread.
        h.postDelayed(new Runnable() {
            @Override public void run() {
                App.get().bg(new App.Job<Object>() {
                    @Override public Object run() {
                        com.npiptv.app.ui.Images.sweepDiskOnce();
                        // Weekly, and only if the file is big and mostly free pages.
                        if (!App.playerOpen && !App.multiOpen) CatalogDb.get(app).vacuumIfWorthwhile();
                        return null;
                    }
                }, new App.Done<Object>() {
                    @Override public void done(Object value, Exception e) {}
                });
            }
        }, 15_000L);
        h.postDelayed(new Runnable() {
            @Override public void run() { warm(app, 0, 0); }
        }, 30_000L);
    }

    private static void warm(final Context c, final int step, final int attempt) {
        if (!Store.get(c).bgCatalog()) return;
        if (!App.foreground || App.playerOpen || App.multiOpen || HealthTest.get(c).isRunning()) {
            if (attempt < 6) {
                h.postDelayed(new Runnable() {
                    @Override public void run() { warm(c, step, attempt + 1); }
                }, 5 * 60 * 1000L);
            }
            return;
        }
        final Source s = App.get().source;
        if (s == null) return;
        final String kind = step == 0 ? "movies" : "series";
        App.get().bg(new App.Job<Object>() {
            @Override public Object run() {
                s.prefetch(kind);
                return null;
            }
        }, new App.Done<Object>() {
            @Override public void done(Object value, Exception e) {
                if (step == 0) {
                    h.postDelayed(new Runnable() {
                        @Override public void run() { warm(c, 1, 0); }
                    }, 20_000L);
                }
            }
        });
    }
}
