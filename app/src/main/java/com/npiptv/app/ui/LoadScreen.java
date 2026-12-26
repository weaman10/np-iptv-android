package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.CatalogProgress;
import com.npiptv.app.data.Source;

/** Shown when a source has been added: how far the lists have come and how long is left. */
final class LoadScreen {
    private static final String[] KINDS = {"live", "movies", "series"};
    private static final String[] NAMES = {Lang.t("Channels"), Lang.t("Movies"), Lang.t("Series")};
    private static final int WAITING = 0, LOADING = 1, READY = 2, FAILED = 3;

    private final Source source;
    private final Runnable open;
    private final FrameLayout root;
    private final TextView title, detail, hint;
    private final TextView[] values = new TextView[3];
    private final ProgressBar[] bars = new ProgressBar[3];
    private final int[] state = new int[3], count = new int[3];
    private final Button button;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (root.getParent() == null) return;
            paint();
            h.postDelayed(this, 300);
        }
    };

    LoadScreen(Context c, String name, Source source, Runnable open) {
        this.source = source;
        this.open = open;
        root = new FrameLayout(c);
        root.setBackgroundColor(Ui.BG);
        LinearLayout card = Ui.col(c);
        card.setBackground(Ui.shape(Ui.BG_SOFT, 18, c, Ui.LINE, 1));
        Ui.pad(card, 30, 26, 30, 26);
        root.addView(card, new FrameLayout.LayoutParams(
                Ui.dp(c, Math.min(620, Math.max(300, Ui.widthDp(c) - 48))),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        LinearLayout brand = Ui.row(c, 10);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.addView(Ui.icon(c, R.drawable.ic_logo, 22, Ui.accent(c)));
        TextView from = Ui.text(c, name == null ? "" : name, 13, Ui.DIM, true);
        from.setSingleLine(true);
        from.setEllipsize(android.text.TextUtils.TruncateAt.END);
        brand.addView(from);
        card.addView(brand);
        title = Ui.text(c, Lang.t("Connecting…"), 26, Ui.TEXT, true);
        title.setPadding(0, Ui.dp(c, 12), 0, 0);
        card.addView(title);
        detail = Ui.text(c, " ", 14, Ui.DIM, false);
        detail.setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 10));
        card.addView(detail);

        for (int i = 0; i < 3; i++) {
            LinearLayout row = Ui.row(c, 10);
            row.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 6));
            row.addView(Ui.text(c, NAMES[i], 15, Ui.TEXT, true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            values[i] = Ui.text(c, Lang.t("Waiting"), 14, Ui.DIM, false);
            row.addView(values[i]);
            card.addView(row);
            ProgressBar b = bars[i] = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
            b.setMax(1000);
            b.setProgressTintList(ColorStateList.valueOf(Ui.accent(c)));
            b.setIndeterminateTintList(ColorStateList.valueOf(Ui.accent(c)));
            b.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.LINE));
            card.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 6)));
        }

        button = new Button(c);
        button.setText(Lang.t("Open the app now"));
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setBackground(Ui.stateBg(c, Ui.CARD, Ui.accent(c), 10, Ui.LINE, 1));
        button.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_focused}, {}},
                new int[]{0xFF06121F, Ui.TEXT}));
        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { leave(); }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 48));
        blp.topMargin = Ui.dp(c, 24);
        card.addView(button, blp);
        hint = Ui.text(c, Lang.t("The rest finishes loading in the background."), 12, Ui.DIM, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Ui.dp(c, 8), 0, 0);
        card.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.post(new Runnable() {
            @Override public void run() { button.requestFocus(); }
        });
    }

    View view() { return root; }

    /** Call when the view is on screen. */
    void start() {
        load(0);
        tick.run();
    }

    private void load(final int i) {
        // Another source was chosen, or a film is playing: opening the section loads it then.
        if (App.get().source != source || App.playerOpen) return;
        state[i] = LOADING;
        App.get().bg(new App.Job<String>() {
            @Override public String run() {
                source.prefetch(KINDS[i]);
                count[i] = i == 0 ? source.liveCount() : i == 1 ? source.movieCount() : source.seriesCount();
                return source.catalogError(KINDS[i]);
            }
        }, new App.Done<String>() {
            @Override public void done(String error, Exception e) {
                boolean failed = e != null || error != null && !error.isEmpty();
                state[i] = failed ? FAILED : READY;
                if (i < 2) { load(i + 1); return; }
                if (root.getParent() == null) return;
                paint();
                if (state[0] == READY) h.postDelayed(new Runnable() {
                    @Override public void run() { leave(); }
                }, 900);
            }
        });
    }

    private void leave() {
        if (root.getParent() == null) return;   // already opened
        h.removeCallbacks(tick);
        open.run();
    }

    private void paint() {
        boolean list = "all".equals(CatalogProgress.kind) && CatalogProgress.running;   // one file with everything
        int now = -1;
        for (int i = 0; i < 3; i++) if (state[i] == LOADING) now = i;
        double part = -1;
        long left = 0;
        if (now >= 0 && (list || KINDS[now].equals(CatalogProgress.kind))) {
            int last = App.get().store.catalogRows(CatalogProgress.kind);
            part = CatalogProgress.fraction(last);
            left = CatalogProgress.etaSeconds(last);
        }
        boolean saving = CatalogProgress.running && (CatalogProgress.saving || part >= 1);
        for (int i = 0; i < 3; i++) {
            boolean busy = i == now || list && now >= 0;
            int rows = list ? (i == 0 ? CatalogProgress.rows : i == 1 ? CatalogProgress.movies : CatalogProgress.series)
                    : i == now && KINDS[i].equals(CatalogProgress.kind) ? CatalogProgress.rows : 0;
            values[i].setText(state[i] == READY ? (count[i] == 0 ? Lang.t("No") : Loader.thousands(count[i]) + "  ✓")
                    : state[i] == FAILED ? Lang.t("Could not be loaded")
                    : !busy ? Lang.t("Waiting") : rows > 0 ? Loader.thousands(rows) : Lang.t("Fetching…"));
            values[i].setTextColor(state[i] == FAILED ? Ui.DANGER : state[i] == READY ? Ui.OK : Ui.DIM);
            bars[i].setIndeterminate(busy && part < 0);
            if (!bars[i].isIndeterminate()) {
                bars[i].setProgress(state[i] == READY ? 1000 : busy ? (int) (part * 1000) : 0);
            }
        }
        if (now < 0) {
            hint.setVisibility(View.INVISIBLE);
            button.setText(Lang.t("Open the app"));
            title.setText(state[0] == FAILED ? Lang.t("The channels could not be loaded") : Lang.t("Done!"));
            detail.setText(state[0] == FAILED ? Lang.t("Check your details in Settings.") : Lang.t("Opening the app…"));
            return;
        }
        String what = list ? Lang.t("the list") : NAMES[now].toLowerCase(java.util.Locale.ROOT);
        title.setText((saving ? Lang.t("Saving ") : Lang.t("Loading ")) + what
                + (part >= 0 && part < 1 ? "  ·  " + (int) (part * 100) + " %" : "…"));
        String time = left > 0 ? Lang.t("About ") + Loader.shortTime(left) + Lang.t(" left") : saving ? Lang.t("Almost done") : Lang.t("Working out the time…");
        detail.setText(list ? Lang.t("Step ") + (saving ? 2 : 1) + Lang.t(" of 2  ·  ") + time
                : now > 0 && state[0] == READY ? time + Lang.t("  ·  The channels are ready, you can start watching") : time);
    }
}
