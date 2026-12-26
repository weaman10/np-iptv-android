package com.npiptv.app.ui;

import android.view.KeyEvent;
import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Remote control rules shared by Live-TV, Filmer and Serier (folders left, content right):
 * RIGHT on a folder opens it and moves into its content (OK does too in Live-TV; in Filmer and
 * Serier it opens the folder and stays, see {@link Host#okStays}), LEFT/BACK in the content goes to
 * the folder that is open, and going right again returns to the same row.
 */
final class FolderNav {
    interface Host {
        /** Position of the open folder. */
        int selected();
        /** Loads the folder; the screen calls {@link FolderNav#onLoaded} when its rows are in. */
        void open(int pos);
        /** A row that only folds out other rows (a country): opens or closes it. False for a real folder. */
        default boolean fold(int pos, boolean openOnly) { return false; }
        /** BACK on a row inside such a country goes to the country. */
        default boolean foldUp(int pos) { return false; }
        /** OK opens the folder but leaves the focus on it. */
        default boolean okStays() { return false; }
        /** Where RIGHT goes when the content has loaded and is empty: the search field. Null = stay. */
        default View whenEmpty() { return null; }
    }

    private final RecyclerView folders, content;
    private final Host host;
    /** The user opened a folder and waits for its content. */
    private boolean openPending;
    /** The section was entered before its folders were loaded. */
    private boolean enterPending;
    /** Content row that had focus when the user went to the folders. */
    private int lastPos = RecyclerView.NO_POSITION;

    FolderNav(RecyclerView folders, RecyclerView content, Host host) {
        this.folders = folders;
        this.content = content;
        this.host = host;
    }

    boolean onKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT && folders.hasFocus()) {
            int pos = focusedPos(folders);
            if (pos < 0 || !host.fold(pos, true)) open(pos, true);
            return true;
        }
        cancel();   // any other key: do not move the focus behind the user's back
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT;
        if ((left || code == KeyEvent.KEYCODE_DPAD_RIGHT) && content.hasFocus()) {
            View next = content.findFocus().focusSearch(left ? View.FOCUS_LEFT : View.FOCUS_RIGHT);
            if (next != null && content.findContainingItemView(next) != null) return false;
            // Right edge: stay instead of jumping up to a button in the header.
            return !left || focusFolder();
        }
        return false;
    }

    /** OK on a folder. */
    void activate(int pos) { open(pos, !host.okStays()); }

    private void open(int pos, boolean moveIn) {
        if (pos < 0 || host.fold(pos, false)) return;
        if (pos != host.selected()) {
            lastPos = RecyclerView.NO_POSITION;
            openPending = moveIn;
            host.open(pos);
        } else if (!moveIn) {
            return;
        } else if (count(content) > 0) {
            focusContent();
        } else {
            View to = host.whenEmpty();
            if (to != null) to.requestFocus();
            else openPending = true;     // still loading
        }
    }

    /** BACK: from the content to its folder, from there to its country; false when at the top. */
    boolean back() {
        if (folders.hasFocus()) return host.foldUp(focusedPos(folders));
        return focusFolder();
    }

    /** The section was opened from the menu. */
    void enter() { enterPending = !focusFolder(); }

    void cancel() { openPending = false; enterPending = false; }

    void onLoaded(boolean any) {
        boolean open = openPending, enter = enterPending;
        cancel();
        if (open) {
            if (!folders.hasFocus()) return;
            View to = any ? null : host.whenEmpty();
            if (any) ListPager.focusRow(content, 0);
            else if (to != null) to.requestFocus();
        } else if (enter) {
            // Only when the focus still waits on this section in the menu.
            View f = folders.getRootView().findFocus();
            if (f == null || f.isSelected()) focusFolder();
        }
    }

    boolean focusFolder() {
        int pos = host.selected();
        if (pos < 0 || pos >= count(folders) || folders.isInTouchMode()) return false;
        if (content.hasFocus()) lastPos = focusedPos(content);
        ListPager.focusRow(folders, pos);
        return true;
    }

    private void focusContent() {
        int pos = lastPos;
        if (pos < 0 || pos >= count(content)) {
            pos = ((LinearLayoutManager) content.getLayoutManager()).findFirstCompletelyVisibleItemPosition();
        }
        ListPager.focusRow(content, Math.max(0, pos));
    }

    private static int count(RecyclerView rv) {
        return rv.getAdapter() == null ? 0 : rv.getAdapter().getItemCount();
    }

    private static int focusedPos(RecyclerView rv) {
        View row = rv.getFocusedChild();
        return row == null ? RecyclerView.NO_POSITION : rv.getChildAdapterPosition(row);
    }
}
