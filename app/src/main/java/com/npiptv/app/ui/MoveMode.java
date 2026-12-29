package com.npiptv.app.ui;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.Lang;

/** Moves one row of a list: UP/DOWN one step, CH+/CH- ten, OK saves, BACK puts it back. */
final class MoveMode {
    interface Host {
        /** Rows 0 to size-1 can change places. */
        int size();
        /** Moves the row in the list on screen and tells its adapter. */
        void move(int from, int to);
        void save(int from, int to);
    }

    private static final int PAGE = 10;
    private static MoveMode now;

    private final RecyclerView rv;
    private final Host host;
    private final int start;
    private int pos;
    private final View cover;
    private final RecyclerView.ItemDecoration frame;

    private MoveMode(Activity a, RecyclerView rv, int pos, String name, Host host) {
        this.rv = rv;
        this.host = host;
        this.start = this.pos = pos;
        // Covers the screen: a touch beside the buttons must not open another list meanwhile.
        FrameLayout all = new FrameLayout(a);
        all.setClickable(true);
        LinearLayout bar = Ui.row(a, 10);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Ui.panelBg(a));
        Ui.pad(bar, 18, 10, 18, 10);
        LinearLayout text = Ui.col(a);
        TextView title = Ui.text(a, name, 15, Ui.TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(title);
        text.addView(Ui.text(a, Lang.t("Up/Down moves  ·  OK saves  ·  Back cancels"), 12, Ui.DIM, false));
        bar.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(button(a, "▲", new Runnable() { @Override public void run() { step(-1); } }));
        bar.addView(button(a, "▼", new Runnable() { @Override public void run() { step(1); } }));
        bar.addView(button(a, "OK", new Runnable() { @Override public void run() { finish(true); } }));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lp.setMargins(Ui.dp(a, 24), 0, Ui.dp(a, 24), Ui.dp(a, 20));
        all.addView(bar, lp);
        cover = all;
        a.addContentView(all, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(a, 2));
        line.setColor(Ui.accent(a));
        frame = new RecyclerView.ItemDecoration() {
            @Override public void onDrawOver(@NonNull Canvas canvas, @NonNull RecyclerView list, @NonNull RecyclerView.State state) {
                View row = list.getLayoutManager() == null ? null : list.getLayoutManager().findViewByPosition(MoveMode.this.pos);
                if (row == null) return;
                Rect r = new Rect(row.getLeft(), row.getTop(), row.getRight(), row.getBottom());
                canvas.drawRect(r, line);
            }
        };
        rv.addItemDecoration(frame);
    }

    private static View button(Activity a, String label, final Runnable run) {
        TextView b = Dialogs.button(a, label, false);
        b.setFocusable(false);   // for touch; the remote has its own keys
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { run.run(); }
        });
        return b;
    }

    static void start(Activity a, RecyclerView rv, int pos, String name, Host host) {
        stop();
        if (pos < 0 || pos >= host.size()) return;
        now = new MoveMode(a, rv, pos, name, host);
    }

    /** True while a row is being moved: the list gets no arrow, OK or number keys then. */
    static boolean onKey(KeyEvent e) {
        if (now == null) return false;
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_DPAD_UP) { if (down) now.step(-1); }
        else if (code == KeyEvent.KEYCODE_DPAD_DOWN) { if (down) now.step(1); }
        else if (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_PAGE_UP) { if (down) now.step(-PAGE); }
        else if (code == KeyEvent.KEYCODE_CHANNEL_DOWN || code == KeyEvent.KEYCODE_PAGE_DOWN) { if (down) now.step(PAGE); }
        // On the way up, or the list would get half a press.
        else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) { if (!down) now.finish(true); }
        else if (code == KeyEvent.KEYCODE_BACK) { if (!down) now.finish(false); }
        else return !e.isSystem();
        return true;
    }

    /** The list is about to be read again: nothing to put back. */
    static void stop() { if (now != null) now.close(); }

    static void cancel() { if (now != null) now.finish(false); }

    private void step(int by) {
        int to = Math.max(0, Math.min(host.size() - 1, pos + by));
        if (to == pos) return;
        host.move(pos, to);
        pos = to;
        rv.scrollToPosition(to);
    }

    private void finish(boolean save) {
        close();
        if (!save && pos != start) { host.move(pos, start); pos = start; }
        if (!rv.isInTouchMode()) ListPager.focusRow(rv, pos);
        if (save && pos != start) host.save(start, pos);
    }

    private void close() {
        now = null;
        rv.removeItemDecoration(frame);
        ((ViewGroup) cover.getParent()).removeView(cover);
    }
}
