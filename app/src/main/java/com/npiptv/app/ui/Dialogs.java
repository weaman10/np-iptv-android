package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Small dark dialog helpers used across the app. */
public final class Dialogs {
    private Dialogs() {}

    public interface TextOk { void ok(String value); }

    /** On a TV remote, RIGHT jumps from a list row to the dialog's action button. */
    public static void jumpRight(View from, final View target) {
        if (from == null || target == null) return;
        from.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, android.view.KeyEvent e) {
                if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                        && e.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                    return target.requestFocus();
                }
                return false;
            }
        });
    }

    public interface CheckList {
        void toggled(int index, boolean checked);
        void cleared();
        void closed();
    }
    public interface Pick { void pick(int index, String value); }

    static Dialog base(Context c) {
        Dialog d = new Dialog(c, android.R.style.Theme_Material_Dialog_NoActionBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.6f);
        }
        return d;
    }

    static LinearLayout panel(Context c) {
        LinearLayout p = Ui.col(c);
        p.setBackground(Ui.panelBg(c));
        Ui.pad(p, 30, 24, 30, 22);
        return p;
    }

    static void show(Dialog d, LinearLayout panel) {
        // An answer from the background can come after the screen is gone.
        if (panel.getContext() instanceof android.app.Activity) {
            android.app.Activity a = (android.app.Activity) panel.getContext();
            if (a.isFinishing() || a.isDestroyed()) return;
        }
        d.setContentView(panel);
        Window w = d.getWindow();
        if (w != null) w.setLayout(Ui.dp(panel.getContext(), 620), ViewGroup.LayoutParams.WRAP_CONTENT);
        d.show();
        w = d.getWindow();
        if (w != null) {
            w.setLayout(Ui.dp(panel.getContext(), 620), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    /**
     * Focus right after show() is refused on boxes with a phone build: a view that is not
     * attached yet counts as touch mode there. Ask again once the window is up.
     */
    static void focus(final View v) {
        // After a touch nothing may take the focus; this is where the first arrow key lands.
        if (android.os.Build.VERSION.SDK_INT >= 26) v.setFocusedByDefault(true);
        v.requestFocus();
        v.post(new Runnable() {
            @Override public void run() { v.requestFocus(); }
        });
    }

    private static LinearLayout buttons(Context c, String okLabel, View.OnClickListener ok,
                                        String cancelLabel, View.OnClickListener cancel) {
        LinearLayout row = Ui.row(c, 10);
        row.setGravity(Gravity.END);
        if (cancelLabel != null) {
            TextView b = button(c, cancelLabel, false);
            b.setOnClickListener(cancel != null ? cancel : new View.OnClickListener() {
                @Override public void onClick(View v) { }
            });
            row.addView(b);
        }
        if (okLabel != null) {
            TextView b = button(c, okLabel, true);
            b.setOnClickListener(ok);
            row.addView(b);
        }
        return row;
    }

    public static TextView button(Context c, String label, boolean accent) {
        return button(c, label, accent, 0);
    }

    public static TextView button(Context c, String label, boolean accent, int iconRes) {
        TextView t = Ui.text(c, label, 15, accent ? 0xFF06121F : Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(c, 20), Ui.dp(c, 10), Ui.dp(c, 20), Ui.dp(c, 10));
        t.setBackground(accent
                ? Ui.stateBg(c, Ui.accent(c), 0xFFFFFFFF, 9, 0, 0)
                : Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1));
        if (iconRes != 0) {
            try {
                Drawable d = c.getResources().getDrawable(iconRes, c.getTheme()).mutate();
                d.setTint(accent ? 0xFF06121F : Ui.TEXT);
                int sz = Ui.dp(c, 15);
                d.setBounds(0, 0, sz, sz);
                t.setCompoundDrawables(d, null, null, null);
                t.setCompoundDrawablePadding(Ui.dp(c, 8));
                t.setGravity(Gravity.CENTER);
            } catch (Exception ignored) {}
        }
        Ui.focusable(t);
        return t;
    }

    /** Detail dialog with a scrollable description and up to two actions. */
    public static void details(Context c, String title, String meta, String body,
                               String actionLabel, final Runnable action,
                               String secondLabel, final Runnable second) {
        final Dialog d = base(c);
        LinearLayout p = panel(c);
        p.addView(Ui.text(c, title, 21, Ui.TEXT, true));
        if (meta != null && !meta.isEmpty()) {
            TextView m = Ui.text(c, meta, 13, Ui.accent(c), true);
            m.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6));
            p.addView(m);
        }
        if (body != null && !body.trim().isEmpty()) {
            ScrollView scroll = new ScrollView(c);
            TextView b = Ui.text(c, body.trim(), 14, Ui.DIM, false);
            b.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 8));
            scroll.addView(b);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 250), 1);   // gives way on a low screen
            p.addView(scroll, slp);
        }
        LinearLayout row = Ui.row(c, 10);
        row.setGravity(Gravity.END);
        TextView close = button(c, Lang.t("Close"), false);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        row.addView(close);
        if (secondLabel != null) {
            TextView b = button(c, secondLabel, false);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    d.dismiss();
                    if (second != null) second.run();
                }
            });
            row.addView(b);
        }
        if (actionLabel != null) {
            TextView b = button(c, actionLabel, true);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    d.dismiss();
                    if (action != null) action.run();
                }
            });
            row.addView(b);
        }
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(c, 10);
        p.addView(row, rlp);
        show(d, p);
        focus(row.getChildAt(row.getChildCount() - 1));
    }

    public static void info(Context c, String title, String message) {
        final Dialog d = base(c);
        LinearLayout p = panel(c);
        p.addView(Ui.text(c, title, 22, Ui.TEXT, true));
        TextView m = Ui.text(c, message, 15, Ui.DIM, false);
        m.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 18));
        p.addView(m);
        LinearLayout b = buttons(c, "OK", new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        }, null, null);
        p.addView(b);
        show(d, p);
        focus(b.getChildAt(b.getChildCount() - 1));
    }

    /** Status dialog whose message can be updated (call from the UI thread). */
    public static final class Status {
        final Dialog dialog;
        final TextView message;
        Status(Dialog d, TextView m) { dialog = d; message = m; }
        public void set(String text) { message.setText(text); }
        public boolean isShowing() { return dialog.isShowing(); }
        public void dismiss() { try { dialog.dismiss(); } catch (Exception ignored) {} }
    }

    public static Status status(Context c, String title, String message, final Runnable onCancel) {
        final Dialog d = base(c);
        LinearLayout p = panel(c);
        p.addView(Ui.text(c, title, 22, Ui.TEXT, true));
        TextView m = Ui.text(c, message, 15, Ui.DIM, false);
        m.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 18));
        p.addView(m);
        LinearLayout b = buttons(c, null, null, Lang.t("Close"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                d.dismiss();
                if (onCancel != null) onCancel.run();
            }
        });
        p.addView(b);
        show(d, p);
        focus(b.getChildAt(0));
        return new Status(d, m);
    }

    public static void confirm(Context c, String title, String message, final Runnable onOk) {
        final Dialog d = base(c);
        LinearLayout p = panel(c);
        p.addView(Ui.text(c, title, 22, Ui.TEXT, true));
        TextView m = Ui.text(c, message, 15, Ui.DIM, false);
        m.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 18));
        p.addView(m);
        LinearLayout b = buttons(c, Lang.t("Yes"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                d.dismiss();
                if (onOk != null) onOk.run();
            }
        }, Lang.t("Cancel"), new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        p.addView(b);
        show(d, p);
        // Start on "Avbryt" so a double OK never runs a destructive action.
        focus(b.getChildAt(0));
    }

    public static void prompt(Context c, String title, String hint, boolean numeric, final TextOk onOk) {
        final Dialog d = base(c);
        LinearLayout p = panel(c);
        p.addView(Ui.text(c, title, 22, Ui.TEXT, true));
        final EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setHintTextColor(Ui.DIM);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(16);
        e.setInputType(numeric
                ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 9, Ui.LINE, 1));
        e.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 48));
        elp.topMargin = Ui.dp(c, 14);
        p.addView(e, elp);

        LinearLayout b = buttons(c, Lang.t("Save"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                String s = e.getText().toString().trim();
                if (s.isEmpty()) return;
                d.dismiss();
                if (onOk != null) onOk.ok(s);
            }
        }, Lang.t("Cancel"), new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(c, 16);
        blp.gravity = Gravity.END;
        p.addView(b, blp);
        // "Klar" on the keyboard saves: no need to find the button behind it.
        final View save = b.getChildAt(b.getChildCount() - 1);
        e.setImeOptions(Ui.IME_FIELD | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, android.view.KeyEvent event) {
                return action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE && save.performClick();
            }
        });
        show(d, p);
        focus(e);
    }

    public static void promptOptional(Context c, String title, String hint, String initial,
                                      boolean numeric, final TextOk onOk) {
        final Dialog d = base(c);
        LinearLayout p = panel(c);
        p.addView(Ui.text(c, title, 22, Ui.TEXT, true));
        final EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(initial == null ? "" : initial);
        e.setSingleLine(true);
        e.setHintTextColor(Ui.DIM);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(16);
        e.setInputType(numeric
                ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT);
        e.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 9, Ui.LINE, 1));
        e.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 48));
        elp.topMargin = Ui.dp(c, 14);
        p.addView(e, elp);

        LinearLayout b = buttons(c, Lang.t("Save"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                String s = e.getText().toString().trim();
                d.dismiss();
                if (onOk != null) onOk.ok(s);
            }
        }, Lang.t("Cancel"), new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(c, 16);
        blp.gravity = Gravity.END;
        p.addView(b, blp);
        // "Klar" on the keyboard saves: no need to find the button behind it.
        final View save = b.getChildAt(b.getChildCount() - 1);
        e.setImeOptions(Ui.IME_FIELD | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int action, android.view.KeyEvent event) {
                return action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE && save.performClick();
            }
        });
        show(d, p);
        focus(e);
    }

    /**
     * TV-friendly checklist. Every toggle is reported immediately, so closing
     * the dialog (even with Back) never loses the selection. Rows are focusable
     * TextViews instead of CheckBoxes, and the buttons stay above the list.
     *
     * When clearLabel is given ("Alla grupper") it becomes the FIRST row of the
     * list and shows its state like every other row: [X] when no group is
     * selected (everything is shown), [ ] as soon as one group is picked.
     */
    public static void checkList(Context c, String title, String info, final String clearLabel,
                                 final String[] labels, boolean[] checked, final CheckList cb) {
        final Dialog d = base(c);
        LinearLayout p = panel(c);
        p.addView(Ui.text(c, title, 21, Ui.TEXT, true));
        if (info != null && !info.isEmpty()) {
            TextView hint = Ui.text(c, info, 12, Ui.DIM, false);
            hint.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6));
            p.addView(hint);
        }
        final TextView[] rows = new TextView[labels.length];
        final boolean[] state = new boolean[labels.length];
        for (int i = 0; i < labels.length; i++) {
            state[i] = checked != null && i < checked.length && checked[i];
        }
        final boolean hasAll = clearLabel != null && !clearLabel.isEmpty();
        final boolean[] allOn = {true};
        if (hasAll) {
            allOn[0] = !anyChecked(state);
        }
        final TextView[] allRef = new TextView[1];
        final TextView[] doneRef = new TextView[1];
        LinearLayout buttonsRow = Ui.row(c, 10);
        buttonsRow.setGravity(Gravity.END);
        TextView done = button(c, Lang.t("Apply"), true);
        doneRef[0] = done;
        done.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { d.dismiss(); }
        });
        buttonsRow.addView(done);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = Ui.dp(c, 6);
        brlp.bottomMargin = Ui.dp(c, 6);
        p.addView(buttonsRow, brlp);

        ScrollView scroll = new ScrollView(c);
        LinearLayout list = Ui.col(c);
        Ui.pad(list, 0, 4, 0, 4);
        scroll.addView(list);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 340), 1);
        p.addView(scroll, slp);

        if (hasAll) {
            final TextView allRow = Ui.text(c, (allOn[0] ? "[X]  " : "[  ]  ") + clearLabel,
                    15, allOn[0] ? Ui.accent(c) : Ui.TEXT, true);
            allRow.setPadding(Ui.dp(c, 12), Ui.dp(c, 9), Ui.dp(c, 12), Ui.dp(c, 9));
            allRow.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
            allRow.setSingleLine(true);
            allRow.setEllipsize(android.text.TextUtils.TruncateAt.END);
            Ui.focusable(allRow);
            jumpRight(allRow, doneRef[0]);
            allRow.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    if (anyChecked(state)) {
                        // Turn "all groups" back on: drop the narrowing selection.
                        for (int i = 0; i < state.length; i++) {
                            state[i] = false;
                            if (rows[i] != null) rows[i].setText("[  ]  " + labels[i]);
                        }
                        allOn[0] = true;
                        allRow.setText("[X]  " + clearLabel);
                        allRow.setTextColor(Ui.accent(c));
                        if (cb != null) cb.cleared();
                    } else {
                        allOn[0] = true;
                        allRow.setText("[X]  " + clearLabel);
                        allRow.setTextColor(Ui.accent(c));
                    }
                }
            });
            allRef[0] = allRow;
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.bottomMargin = Ui.dp(c, 6);
            list.addView(allRow, alp);
        }

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            final TextView row = Ui.text(c,
                    (state[i] ? "[X]  " : "[  ]  ") + labels[i], 15, Ui.TEXT, false);
            row.setPadding(Ui.dp(c, 12), Ui.dp(c, 9), Ui.dp(c, 12), Ui.dp(c, 9));
            row.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
            row.setSingleLine(true);
            row.setEllipsize(android.text.TextUtils.TruncateAt.END);
            Ui.focusable(row);
            jumpRight(row, doneRef[0]);
            row.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    state[idx] = !state[idx];
                    row.setText((state[idx] ? "[X]  " : "[  ]  ") + labels[idx]);
                    if (hasAll && allRef[0] != null) {
                        allOn[0] = !anyChecked(state);
                        allRef[0].setText((allOn[0] ? "[X]  " : "[  ]  ") + clearLabel);
                        allRef[0].setTextColor(allOn[0] ? Ui.accent(c) : Ui.TEXT);
                    }
                    if (cb != null) cb.toggled(idx, state[idx]);
                }
            });
            rows[i] = row;
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = Ui.dp(c, 3);
            list.addView(row, rlp);
        }
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface dialog) {
                if (cb != null) cb.closed();
            }
        });
        show(d, p);
        if (hasAll && allRef[0] != null) focus(allRef[0]);
        else if (rows.length > 0) focus(rows[0]);
        else focus(done);
    }

    private static boolean anyChecked(boolean[] state) {
        if (state == null) return false;
        for (boolean b : state) if (b) return true;
        return false;
    }

    public static void choose(Context c, String title, final String[] items, final Pick onPick) {
        choose(c, title, items, onPick, null);
    }

    /** Like {@link #choose} but runs {@code onDismiss} whenever the dialog closes (pick, Stäng, back). */
    public static void choose(Context c, String title, final String[] items, final Pick onPick,
                              final Runnable onDismiss) {
        final Dialog d = base(c);
        if (onDismiss != null) {
            d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                @Override public void onDismiss(android.content.DialogInterface di) { onDismiss.run(); }
            });
        }
        LinearLayout p = panel(c);
        p.addView(Ui.text(c, title, 22, Ui.TEXT, true));
        // As tall as its rows, up to a limit.
        ScrollView scroll = new ScrollView(c) {
            @Override protected void onMeasure(int w, int hs) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(Math.min(MeasureSpec.getSize(hs), Ui.dp(getContext(), 380)),
                        MeasureSpec.AT_MOST));
            }
        };
        LinearLayout list = Ui.col(c);
        Ui.pad(list, 0, 12, 0, 6);
        scroll.addView(list);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        slp.topMargin = Ui.dp(c, 8);
        p.addView(scroll, slp);

        final List<TextView> rows = new ArrayList<>();
        LinearLayout closeRow = buttons(c, Lang.t("Close"), new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        }, null, null);
        final View closeBtn = closeRow.getChildAt(closeRow.getChildCount() - 1);
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            TextView row = Ui.text(c, items[i], 15, Ui.TEXT, false);
            row.setPadding(Ui.dp(c, 14), Ui.dp(c, 11), Ui.dp(c, 14), Ui.dp(c, 11));
            row.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
            Ui.focusable(row);
            jumpRight(row, closeBtn);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    d.dismiss();
                    if (onPick != null) onPick.pick(index, items[index]);
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = Ui.dp(c, 5);
            list.addView(row, rlp);
            rows.add(row);
        }

        p.addView(closeRow);
        show(d, p);
        if (!rows.isEmpty()) focus(rows.get(markedIndex(items)));
    }

    /** Index of the row marked as current ("✓ …" or "används nu"), else 0. */
    static int markedIndex(String[] items) {
        if (items == null) return 0;
        for (int i = 0; i < items.length; i++) {
            String s = items[i];
            if (s != null && (s.startsWith("✓") || s.contains(Lang.t("in use now")))) return i;
        }
        return 0;
    }
}
