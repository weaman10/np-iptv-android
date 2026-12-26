package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.View;
import androidx.recyclerview.widget.RecyclerView;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.npiptv.app.App;

public final class Ui {
    private Ui() {}

    public static final int[] ACCENTS = {
            Color.parseColor("#38B6FF"), Color.parseColor("#FFB020"),
            Color.parseColor("#3ED598"), Color.parseColor("#B48CFF"),
            Color.parseColor("#FF8FA6"), Color.parseColor("#FF7A45"),
            Color.parseColor("#38E0C8"), Color.parseColor("#D7DEE9"),
            // One per theme, in the same order (THEME_ACCENT).
            0xFF4CC2FF, 0xFFFF9E80, 0xFFC9A2FF, 0xFFC6F24E, 0xFF5BE7A9, 0xFFFFC04D
    };
    public static final String[] ACCENT_NAMES = {
            Lang.t("Blue"), Lang.t("Amber"), Lang.t("Green"), Lang.t("Purple"), Lang.t("Pink"), "Orange", Lang.t("Turquoise"), Lang.t("Grey"),
            Lang.t("Sky"), Lang.t("Coral"), Lang.t("Lavender"), "Lime", "Mint", Lang.t("Gold")
    };

    /** Index in ACCENTS of the first theme's own colour. */
    public static final int THEME_ACCENT = 8;

    public static final String[] THEME_NAMES = {
            Lang.t("Midnight"), Lang.t("Deep sea"), Lang.t("Dusk"), Lang.t("Pitch black"), Lang.t("Aurora"), Lang.t("Ember")
    };
    /** Background, soft surface, card, focused card, line, text, dimmed text. */
    private static final int[][] THEMES = {
            {0xFF070B12, 0xFF0F1624, 0xFF182235, 0xFF22324F, 0xFF3A4E70, 0xFFF1F5FC, 0xFFA9B7CC},
            {0xFF03141A, 0xFF08222B, 0xFF0E323E, 0xFF144453, 0xFF2C6172, 0xFFEAF7FA, 0xFFA6C3CB},
            {0xFF120A1F, 0xFF1C1230, 0xFF291B45, 0xFF3A265F, 0xFF5A418A, 0xFFF6F1FF, 0xFFBFB2D6},
            {0xFF000000, 0xFF0B0B0D, 0xFF151518, 0xFF27272C, 0xFF45454E, 0xFFF5F5F7, 0xFFB4B4BC},
            {0xFF04140C, 0xFF0A2117, 0xFF102F21, 0xFF174231, 0xFF2F6650, 0xFFECF8F2, 0xFFA5C4B6},
            {0xFF17100B, 0xFF231810, 0xFF332318, 0xFF49311C, 0xFF73522F, 0xFFFBF3EA, 0xFFCFBCA8}
    };

    public static int BG = THEMES[0][0];
    public static int BG_SOFT = THEMES[0][1];
    public static int CARD = THEMES[0][2];
    public static int CARD_FOCUS = THEMES[0][3];
    public static int LINE = THEMES[0][4];
    public static int TEXT = THEMES[0][5];
    public static int DIM = THEMES[0][6];
    public static final int OK = Color.parseColor("#3ED598");
    public static final int WARN = Color.parseColor("#FFB020");
    public static final int DANGER = Color.parseColor("#FF8A94");

    /** @param part 0 background, 1 soft surface, 2 card … */
    public static int themeColor(int index, int part) { return THEMES[index][part]; }

    /** Dialog background. */
    public static Drawable panelBg(Context c) { return shape(BG_SOFT, 16, c, LINE, 1); }

    public static void applyTheme(Context c) {
        int i = 0;
        try { i = App.get().store.themeIndex(); } catch (Exception ignored) {}
        if (i < 0 || i >= THEMES.length) i = 0;
        BG = THEMES[i][0];
        BG_SOFT = THEMES[i][1];
        CARD = THEMES[i][2];
        CARD_FOCUS = THEMES[i][3];
        LINE = THEMES[i][4];
        TEXT = THEMES[i][5];
        DIM = THEMES[i][6];
    }

    public static int accent(Context c) {
        int i = 0;
        try { i = App.get().store.accentIndex(); } catch (Exception ignored) {}
        if (i < 0 || i >= ACCENTS.length) i = 0;
        return ACCENTS[i];
    }

    public static int widthDp(Context c) {
        return (int) (c.getResources().getDisplayMetrics().widthPixels
                / c.getResources().getDisplayMetrics().density);
    }

    public static int heightDp(Context c) {
        return (int) (c.getResources().getDisplayMetrics().heightPixels
                / c.getResources().getDisplayMetrics().density);
    }

    /** True on 720p/1080p TV panels that report roughly 960x540 dp. */
    public static boolean isCompact(Context c) {
        return widthDp(c) < 1180;
    }

    private static Boolean tvCache;

    /**
     * True on a television (Android TV, Leanback, or a TV in TV UI mode).
     * Picture-in-picture is disabled there: it only fights the TV's own
     * window handling.
     */
    public static boolean isTelevision(Context c) {
        if (tvCache != null) return tvCache;
        boolean tv = false;
        try {
            android.app.UiModeManager m = (android.app.UiModeManager)
                    c.getSystemService(Context.UI_MODE_SERVICE);
            if (m != null && m.getCurrentModeType()
                    == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) tv = true;
        } catch (Exception ignored) {}
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            if (pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
                    || pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEVISION)) {
                tv = true;
            }
        } catch (Exception ignored) {}
        tvCache = tv;
        return tv;
    }

    /** Picture-in-picture is only offered on phones and tablets. */
    public static boolean allowPip(Context c) {
        if (isTelevision(c)) return false;
        try {
            return c.getPackageManager()
                    .hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
        } catch (Exception e) {
            return false;
        }
    }

    /** Phone/small panel layout (landscape phones and very small TVs). */
    public static boolean isNarrow(Context c) {
        return widthDp(c) < 900;
    }

    public static int healthColor(String state) {
        if ("ok".equals(state)) return OK;
        if ("slow".equals(state)) return WARN;
        if ("bad".equals(state) || "unclear".equals(state)) return DANGER;
        return 0xFF5E6B80;
    }

    public static int alpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static ImageView icon(Context c, int resId, int sizeDp, int color) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(resId);
        iv.setColorFilter(color);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return iv;
    }

    public static void tintIcon(ImageView iv, int color) {
        if (iv != null) iv.setColorFilter(color);
    }

    public static class LangTextView extends TextView {
        private boolean busy;
        private ColorStateList idleColor;
        /** List that shows placeholders while this text says that it is loading. */
        Busy.Placeholders placeholders;

        public LangTextView(Context c) { super(c); }
        @Override public void setText(CharSequence text, BufferType type) {
            String s = text == null ? "" : text.toString();
            super.setText(s, type);
            setBusy(Busy.isBusy(s));
        }

        boolean busy() { return busy; }

        /** Spinning ring and brighter text while something is loading. */
        private void setBusy(boolean on) {
            if (on == busy) return;
            busy = on;
            if (on) {
                idleColor = getTextColors();
                setTextColor(TEXT);
                setCompoundDrawablePadding(dp(getContext(), 8));
                setCompoundDrawables(new Busy.Ring(Math.round(getTextSize() * 1.35f), accent(getContext())), null, null, null);
            } else {
                if (getCurrentTextColor() == TEXT) setTextColor(idleColor);
                setCompoundDrawables(null, null, null, null);
            }
            if (placeholders != null) placeholders.changed();
        }
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView tv = new LangTextView(c);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(sp, 10));   // smaller cannot be read from the sofa
        tv.setTextColor(color);
        if (bold) tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
        tv.setIncludeFontPadding(false);
        tv.setText(s == null ? "" : s);   // last: a loading text remembers its colour and sizes its ring
        return tv;
    }

    /** Other fields: same reason, the title of the dialog disappears otherwise. */
    public static final int IME_FIELD = android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
            | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI;

    /** Search fields: the keyboard must not cover the hits with its own full-screen field. */
    public static final int IME_SEARCH = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
            | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI;

    public static LinearLayout row(Context c, int gapDp) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(android.view.Gravity.CENTER_VERTICAL);
        if (gapDp > 0) {
            android.graphics.drawable.GradientDrawable gap = new android.graphics.drawable.GradientDrawable();
            gap.setSize(dp(c, gapDp), 0);
            l.setDividerDrawable(gap);
            l.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        }
        return l;
    }

    /** Vertical list whose rows are as wide as the list (the default wraps them to their text). */
    public static androidx.recyclerview.widget.LinearLayoutManager list(Context c) {
        return new androidx.recyclerview.widget.LinearLayoutManager(c) {
            // Only the rows take focus: an empty list would trap the remote on a grey box.
            @Override public void onAttachedToWindow(RecyclerView view) {
                super.onAttachedToWindow(view);
                view.setFocusable(false);
            }

            // The animated scroll can recycle the focused row, which throws the focus out to the menu.
            @Override public boolean requestChildRectangleOnScreen(RecyclerView parent, View child,
                    android.graphics.Rect rect, boolean immediate, boolean focusedChildVisible) {
                return super.requestChildRectangleOnScreen(parent, child, rect, true, focusedChildVisible);
            }

            @Override public androidx.recyclerview.widget.RecyclerView.LayoutParams generateDefaultLayoutParams() {
                return new androidx.recyclerview.widget.RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        };
    }

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static GradientDrawable shape(int fill, float radiusDp, Context c, int strokeColor, float strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeColor != 0 && strokeDp > 0) g.setStroke(dp(c, strokeDp), strokeColor);
        return g;
    }

    public static StateListDrawable stateBg(Context c, int fill, int fillFocus, float radiusDp, int stroke, float strokeDp) {
        StateListDrawable s = new StateListDrawable();
        int a = accent(c);
        // A TV remote needs an unmistakable focus ring: 2 dp accent border.
        float ring = Math.max(strokeDp, 2f);
        s.addState(new int[]{android.R.attr.state_focused},
                shape(fillFocus, radiusDp, c, a, ring));
        s.addState(new int[]{android.R.attr.state_pressed},
                shape(fillFocus, radiusDp, c, a, ring));
        // No ring: that always means "here is the focus".
        s.addState(new int[]{android.R.attr.state_selected},
                shape(fillFocus, radiusDp, c, 0, 0));
        s.addState(new int[]{}, shape(fill, radiusDp, c, stroke, strokeDp));
        return s;
    }

    /**
     * Like {@link #stateBg}, for places where the resting state is already lit (a chosen tab,
     * a programme on air): the focus is a thick white ring that cannot be mistaken for it.
     */
    public static StateListDrawable ringBg(Context c, int fill, int fillFocus, float radiusDp, int stroke) {
        StateListDrawable s = new StateListDrawable();
        Drawable ring = shape(fillFocus, radiusDp, c, TEXT, 3);
        s.addState(new int[]{android.R.attr.state_focused}, ring);
        s.addState(new int[]{android.R.attr.state_pressed}, ring);
        s.addState(new int[]{}, shape(fill, radiusDp, c, stroke, 1));
        return s;
    }

    /**
     * Standard TV interaction: short press = click, holding for ~0.7 s = secondary action.
     * Works with both the remote (OK) and touch.
     */
    public static void press(final View v, final Runnable onClick, final Runnable onHold) {
        final Handler handler = new Handler(Looper.getMainLooper());
        final boolean[] fired = {false};
        final boolean[] suppress = {false};
        final float[] down = {0f, 0f};
        final Runnable hold = new Runnable() {
            @Override public void run() {
                fired[0] = true;
                try {
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                } catch (Exception ignored) {}
            }
        };

        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                if (suppress[0]) { suppress[0] = false; return; }
                if (onClick != null) onClick.run();
            }
        });

        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        fired[0] = false;
                        suppress[0] = false;
                        down[0] = e.getX();
                        down[1] = e.getY();
                        handler.removeCallbacks(hold);
                        handler.postDelayed(hold, 700);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getX() - down[0];
                        float dy = e.getY() - down[1];
                        if (Math.abs(dx) > dp(view.getContext(), 12)
                                || Math.abs(dy) > dp(view.getContext(), 12)) {
                            handler.removeCallbacks(hold);
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        handler.removeCallbacks(hold);
                        if (fired[0]) {
                            fired[0] = false;
                            view.setPressed(false);   // the view itself never sees this lift
                            handler.postDelayed(new Runnable() {
                                @Override public void run() {
                                    if (onHold != null) onHold.run();
                                }
                            }, 60);
                            return true;
                        }
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        handler.removeCallbacks(hold);
                        fired[0] = false;
                        break;
                }
                return false;
            }
        });

        v.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View view, int keyCode, android.view.KeyEvent event) {
                if (keyCode == android.view.KeyEvent.KEYCODE_MENU && onHold != null) {
                    if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                        onHold.run();
                        return true;
                    }
                    return event.getAction() == android.view.KeyEvent.ACTION_DOWN;
                }
                if (keyCode != android.view.KeyEvent.KEYCODE_DPAD_CENTER
                        && keyCode != android.view.KeyEvent.KEYCODE_ENTER) return false;
                if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                    if (event.getRepeatCount() == 0) {
                        fired[0] = false;
                        suppress[0] = false;
                        handler.removeCallbacks(hold);
                        handler.postDelayed(hold, 700);
                    }
                } else if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(hold);
                    if (fired[0]) {
                        fired[0] = false;
                        suppress[0] = true;
                        handler.postDelayed(new Runnable() {
                            @Override public void run() {
                                if (onHold != null) onHold.run();
                            }
                        }, 80);
                        handler.postDelayed(new Runnable() {
                            @Override public void run() { suppress[0] = false; }
                        }, 1200);
                    }
                }
                return false;
            }
        });
    }

    /** Click/hold callback that receives the bound adapter position. */
    public interface IntCallback { void run(int position); }

    /**
     * Same interaction as {@link #press}, but meant to be installed ONCE per view
     * holder (in onCreateViewHolder): the position is read from the holder when the
     * click/hold happens, so nothing has to be re-created while scrolling.
     * Clicks on a holder that is not bound (NO_POSITION) are ignored.
     */
    public static void pressIndexed(final View v, final RecyclerView.ViewHolder holder,
                                    final IntCallback onClick, final IntCallback onHold) {
        press(v, onClick == null ? null : new Runnable() {
            @Override public void run() {
                int pos = holder.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) onClick.run(pos);
            }
        }, onHold == null ? null : new Runnable() {
            @Override public void run() {
                int pos = holder.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) onHold.run(pos);
            }
        });
    }

    public static void focusable(View v) {
        v.setFocusable(true);
        v.setFocusableInTouchMode(false);
        v.setClickable(true);
    }

    public static void focusScale(final View v) {
        v.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View view, boolean hasFocus) {
                view.animate().scaleX(hasFocus ? 1.035f : 1f).scaleY(hasFocus ? 1.035f : 1f)
                        .setDuration(120).start();
                view.setElevation(hasFocus ? dp(v.getContext(), 10) : 0);
            }
        });
    }

    public static View pill(Context c, String label, int color) {
        TextView t = text(c, label, 11, color, true);
        t.setBackground(shape(alpha(accent(c), 0x33), 99, c, 0, 0));
        t.setPadding(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4));
        return t;
    }

    public static void margins(View v, int l, int t, int r, int b) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            Context c = v.getContext();
            ((ViewGroup.MarginLayoutParams) lp).setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        }
    }

    public static void pad(View v, int l, int t, int r, int b) {
        Context c = v.getContext();
        v.setPadding(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
    }

    /** Requests focus on the first focusable descendant, depth first. */
    public static boolean focusFirst(View root) {
        if (root == null) return false;
        if (root.isFocusable() && root.getVisibility() == View.VISIBLE) {
            if (root.requestFocus()) return true;
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (focusFirst(g.getChildAt(i))) return true;
            }
        }
        return false;
    }

    /** Redraws a list while keeping focus on the same row and control, or the nearest row. */
    public static void redrawList(final View root, final RecyclerView rv,
                                  final RecyclerView.Adapter<?> adapter) {
        redrawList(root, rv, adapter, -1);
    }

    /** @param moved where the focused row is after the change, -1 = same position */
    public static void redrawList(final View root, final RecyclerView rv,
                                  final RecyclerView.Adapter<?> adapter, int moved) {
        if (adapter == null) return;
        View row = rv.getFocusedChild();
        final int was = row == null ? -1 : rv.getChildAdapterPosition(row);
        final int pos = was < 0 || moved < 0 ? was : moved;
        final int part = row == null ? -1 : row.getFocusables(View.FOCUS_DOWN).indexOf(row.findFocus());
        adapter.notifyDataSetChanged();
        if (pos < 0) return;
        if (adapter.getItemCount() == 0) {
            focusFirst(root);
            return;
        }
        if (pos != was) rv.scrollToPosition(pos);
        // After layout but before drawing, so the focus never flashes somewhere else.
        rv.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                rv.getViewTreeObserver().removeOnPreDrawListener(this);
                RecyclerView.LayoutManager lm = rv.getLayoutManager();
                if (rv.hasFocus() || lm == null) return true;
                View v = lm.findViewByPosition(Math.min(pos, adapter.getItemCount() - 1));
                if (v == null) return true;
                java.util.ArrayList<View> parts = v.getFocusables(View.FOCUS_DOWN);
                if (part < 0 || part >= parts.size() || !parts.get(part).requestFocus()) focusFirst(v);
                return true;
            }
        });
    }

    public static Drawable clear() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.TRANSPARENT);
        return g;
    }
}
