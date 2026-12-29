package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.data.CatalogProgress;
import com.npiptv.app.data.Store;

/**
 * "Laddar…" text with real progress: rows imported and an estimate of
 * the time left, taken from the previous import of the same catalogue. Cheap:
 * one TextView update every 600 ms while something is actually loading.
 */
public final class Loader {
    private final TextView view;
    private final String label;
    private final String unit;
    private final String kind;
    private final Store store;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean running;

    private final Runnable step = new Runnable() {
        @Override public void run() {
            if (!running) return;
            paint();
            h.postDelayed(this, 600);
        }
    };

    private Loader(TextView view, String label, String unit, String kind) {
        this.view = view;
        this.label = label;
        this.unit = unit;
        this.kind = kind;
        this.store = Store.get(App.get());
    }

    public static Loader start(Context c, TextView view, String label, String unit, String kind) {
        Loader l = new Loader(view, label, unit, kind);
        l.running = true;
        l.paint();
        l.h.postDelayed(l.step, 600);
        return l;
    }

    public void stop(String text) {
        running = false;
        h.removeCallbacks(step);
        if (text != null && view != null) view.setText(text);
    }

    public boolean isRunning() { return running; }

    private void paint() {
        if (view == null) return;
        StringBuilder sb = new StringBuilder(label);
        boolean all = "all".equals(CatalogProgress.kind);   // a playlist: one file with everything
        if (kind != null && (all || kind.equals(CatalogProgress.kind)) && CatalogProgress.running) {
            int rows = !all || "live".equals(kind) ? CatalogProgress.rows
                    : "movies".equals(kind) ? CatalogProgress.movies : CatalogProgress.series;
            if (rows > 0) {
                sb.append(' ').append(thousands(rows)).append(Lang.n(rows, " " + unit));
                int last = store.catalogRows(CatalogProgress.kind);
                double part = CatalogProgress.fraction(last);
                if (part >= 1) sb.append(Lang.t("  ·  almost done"));
                else if (part >= 0) sb.append("  ·  ").append((int) (part * 100)).append(" %");
                long eta = CatalogProgress.etaSeconds(last);
                if (eta > 0) sb.append(Lang.t("  ·  about ")).append(shortTime(eta)).append(Lang.t(" left"));
            }
        }
        view.setText(sb.append('…').toString());
    }

    /** "8 s", "1 min", "2 min" - never longer than needed. */
    public static String shortTime(long seconds) {
        if (seconds < 60) return Math.max(1, seconds) + " s";
        long min = Math.round(seconds / 60.0);
        return min + " min";
    }

    public static String thousands(int n) {
        String s = String.valueOf(n);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            sb.append(s.charAt(i));
            if (++count % 3 == 0 && i > 0) sb.append(' ');
        }
        return sb.reverse().toString();
    }
}
