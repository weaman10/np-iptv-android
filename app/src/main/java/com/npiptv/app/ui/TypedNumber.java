package com.npiptv.app.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Number keys: 1 2 5 = channel 125, shown in the corner until the pause that ends the number. */
final class TypedNumber {
    interface Go { void go(String number); }

    private final FrameLayout root;
    private final Go go;
    private final Handler h = new Handler(Looper.getMainLooper());
    private String typed = "";
    private TextView view;
    private final Runnable done = new Runnable() { @Override public void run() { finish(); } };

    TypedNumber(FrameLayout root, Go go) { this.root = root; this.go = go; }

    /** True when the key belonged to a channel number. on = a new number may be started. */
    boolean key(int code, boolean on) {
        int digit = digit(code);
        if (digit < 0) {
            if (typed.isEmpty()) return false;
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) { finish(); return true; }
            show("");
            return code == KeyEvent.KEYCODE_BACK;
        }
        if (!on) return false;
        show((typed.length() >= 5 ? "" : typed) + digit);
        h.postDelayed(done, typed.length() >= 5 ? 300 : 1800);
        return true;
    }

    static int digit(int code) {
        return code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9 ? code - KeyEvent.KEYCODE_0
                : code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9 ? code - KeyEvent.KEYCODE_NUMPAD_0 : -1;
    }

    void clear() { if (!typed.isEmpty()) show(""); }

    private void finish() {
        String number = typed.replaceFirst("^0+", "");
        show("");
        if (!number.isEmpty()) go.go(number);
    }

    private void show(String text) {
        h.removeCallbacks(done);
        typed = text;
        Context c = root.getContext();
        if (view == null) {
            view = Ui.text(c, "", 44, Ui.TEXT, true);
            view.setBackground(Ui.shape(Ui.alpha(Ui.BG, 0xD0), 12, c, 0, 0));
            Ui.pad(view, 22, 8, 22, 8);
        }
        if (view.getParent() == null) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            lp.topMargin = lp.rightMargin = Ui.dp(c, 40);
            root.addView(view, lp);
        }
        view.setText(text);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }
}
