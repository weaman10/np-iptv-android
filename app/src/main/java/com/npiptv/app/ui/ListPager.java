package com.npiptv.app.ui;

import android.view.KeyEvent;
import android.view.View;
import android.view.ViewParent;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.data.PageJump;

/** CH+/CH- and PAGE_UP/PAGE_DOWN jump one screen in a vertical channel list. */
public final class ListPager {
    private ListPager() {}

    /** Handles the key when focus is somewhere inside a vertical list; false otherwise. */
    public static boolean onKey(View focus, KeyEvent e) {
        int code = e.getKeyCode();
        boolean up = code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_PAGE_UP;
        if (!up && code != KeyEvent.KEYCODE_CHANNEL_DOWN && code != KeyEvent.KEYCODE_PAGE_DOWN) return false;
        // The rows hold horizontal programme strips: walk past them to the vertical list.
        RecyclerView rv = null;
        View child = null;
        View at = focus;
        while (at != null && rv == null) {
            ViewParent parent = at.getParent();
            if (!(parent instanceof View)) return false;
            child = at;
            at = (View) parent;
            if (at instanceof RecyclerView
                    && ((RecyclerView) at).getLayoutManager() instanceof LinearLayoutManager
                    && ((RecyclerView) at).getLayoutManager().canScrollVertically()) rv = (RecyclerView) at;
        }
        if (rv == null || rv.getAdapter() == null) return false;
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
        int count = rv.getAdapter().getItemCount();
        int cur = rv.getChildAdapterPosition(child);
        if (cur < 0) return true;
        int page = PageJump.pageSize(lm.findFirstVisibleItemPosition(), lm.findLastVisibleItemPosition(), count);
        int target = PageJump.target(cur, count, page, up);
        if (target != cur) focusRow(rv, target);
        return true;
    }

    /** Focuses a row, at once when it is on screen and otherwise after scrolling to it. */
    static void focusRow(final RecyclerView rv, final int pos) {
        final LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
        if (lm == null) return;
        View row = rv.isLayoutRequested() ? null : lm.findViewByPosition(pos);
        if (row != null && lm.isViewPartiallyVisible(row, true, true) && Ui.focusFirst(row)) return;
        lm.scrollToPosition(pos);
        rv.post(new Runnable() {
            @Override public void run() { tryFocus(rv, lm, pos, 0); }
        });
    }

    private static void tryFocus(final RecyclerView rv, final LinearLayoutManager lm,
                                 final int pos, final int attempt) {
        View row = lm.findViewByPosition(pos);
        if (row != null) {
            Ui.focusFirst(row);
            return;
        }
        if (attempt < 4) {
            rv.postDelayed(new Runnable() {
                @Override public void run() { tryFocus(rv, lm, pos, attempt + 1); }
            }, 50);
            return;
        }
        int first = lm.findFirstVisibleItemPosition();
        View fallback = first >= 0 ? lm.findViewByPosition(first) : null;
        if (fallback == null && rv.getChildCount() > 0) fallback = rv.getChildAt(0);
        if (fallback != null) Ui.focusFirst(fallback);
    }
}
