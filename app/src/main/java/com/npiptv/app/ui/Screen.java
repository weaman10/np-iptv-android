package com.npiptv.app.ui;

import android.view.KeyEvent;
import android.view.View;

/** A page inside the app shell. */
public interface Screen {
    View view();
    void onResume();
    /** @return true when the screen consumed the back press. */
    boolean onBack();
    /** Sees every key before the shell. @return true when consumed. */
    default boolean onKey(KeyEvent e) { return false; }
    /** Entered from the menu with the remote. @return true when the screen places the focus itself. */
    default boolean onEnter() { return false; }
    /** The section was chosen in the menu while it was already open: back to its list. */
    default void onReselect() {}
    /** Where the remote starts on the first visit. */
    default View start() { return view(); }
    /** The column beside the menu (groups, tabs): hidden while the unfolded menu covers most of it. */
    default View side() { return null; }
}
