package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * The app's one way of showing that something is loading: a spinning ring beside every
 * "Searching…/Loading…" text ({@link Ui.LangTextView} turns it on by itself) and
 * shimmering placeholders in lists that are still empty ({@link #placeholders}).
 */
final class Busy {
    private Busy() {}

    private static final String[] VERBS = Lang.t("Searching|Loading|Fetching|Finding|Reading|Connecting|Buffering").split("\\|");

    /** A status text about ongoing work, not a title that happens to start with the same word. */
    static boolean isBusy(String s) {
        if (s.endsWith(Lang.t("updating…"))) return true;
        if (s.length() > 90) return false;   // a description, not a status
        for (String v : VERBS) {
            if (s.startsWith(v)) return s.indexOf('…') > 0 || s.startsWith(Lang.t("Searching channels "))
                    || s.startsWith(Lang.t("Searching movies ")) || s.startsWith(Lang.t("Searching series "));
        }
        return false;
    }

    /** Redraws about 30 times a second, but only while it is actually on screen. */
    private abstract static class Moving extends Drawable implements Runnable {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        void nextFrame() { scheduleSelf(this, SystemClock.uptimeMillis() + 33); }

        @Override public void run() { invalidateSelf(); }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Ring with a fading tail. */
    static final class Ring extends Moving {
        private final int size, color;

        Ring(int size, int color) {
            this.size = size;
            this.color = color;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setBounds(0, 0, size, size);
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }

        @Override public void draw(Canvas canvas) {
            float w = getBounds().width(), stroke = w * 0.14f, cx = getBounds().exactCenterX(), cy = getBounds().exactCenterY();
            paint.setStrokeWidth(stroke);
            float r = (w - stroke) / 2;
            paint.setShader(null);
            paint.setColor(Ui.alpha(color, 0x2A));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setColor(color);
            paint.setShader(new SweepGradient(cx, cy, new int[]{Ui.alpha(color, 0), color}, new float[]{0.1f, 0.8f}));
            canvas.save();
            canvas.rotate(SystemClock.uptimeMillis() % 900 * 0.4f, cx, cy);
            canvas.drawArc(cx - r, cy - r, cx + r, cy + r, 36, 252, false, paint);
            canvas.restore();
            nextFrame();
        }
    }

    /** Placeholder posters (grid) or rows (list) with a light sweeping across, while {@code status} is busy. */
    static final class Placeholders extends Moving {
        private final RecyclerView list;
        private final Ui.LangTextView status;
        private final Matrix matrix = new Matrix();
        private boolean shown;

        Placeholders(RecyclerView list, Ui.LangTextView status) { this.list = list; this.status = status; }

        /** The status text changed: start, or fade the arrived content in. */
        void changed() {
            if (!status.busy() && shown) {
                shown = false;
                list.setAlpha(0.2f);
                list.animate().alpha(1f).setDuration(220).start();
            }
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            RecyclerView.Adapter<?> a = list.getAdapter();
            if (!status.busy() || (a != null && a.getItemCount() > 0)) return;
            shown = true;
            Context c = list.getContext();
            float w = list.getWidth(), h = list.getHeight(), band = w * 0.5f;
            LinearGradient g = new LinearGradient(0, 0, band, 0, new int[]{Ui.CARD, Ui.CARD_FOCUS, Ui.CARD}, null, Shader.TileMode.CLAMP);
            matrix.setTranslate(SystemClock.uptimeMillis() % 1400 / 1400f * (w + band) - band, 0);
            g.setLocalMatrix(matrix);
            paint.setShader(g);
            float left = list.getPaddingLeft(), top = list.getPaddingTop(), right = w - list.getPaddingRight();
            int gap = Ui.dp(c, 10), r = Ui.dp(c, 9), line = Ui.dp(c, 10);
            if (list.getLayoutManager() instanceof GridLayoutManager) {
                int span = ((GridLayoutManager) list.getLayoutManager()).getSpanCount();
                float cell = (right - left) / span, poster = (cell - gap) * 1.36f;
                for (float y = top + gap; y < h; y += poster + 5 * line) {
                    for (int i = 0; i < span; i++) {
                        float x = left + i * cell + gap;
                        canvas.drawRoundRect(x, y, x + cell - 2 * gap, y + poster, r, r, paint);
                        canvas.drawRoundRect(x, y + poster + line, x + (cell - gap) * 0.7f, y + poster + 2 * line, line / 2f, line / 2f, paint);
                    }
                }
            } else {
                int row = Ui.dp(c, 46);
                for (float y = top + gap; y < h; y += row + gap) {
                    canvas.drawRoundRect(left, y, left + row * 1.4f, y + row, r, r, paint);
                    float x = left + row * 1.4f + 1.5f * gap;
                    canvas.drawRoundRect(x, y + row * 0.18f, x + (right - x) * 0.45f, y + row * 0.18f + line, line / 2f, line / 2f, paint);
                    canvas.drawRoundRect(x, y + row * 0.62f, x + (right - x) * 0.28f, y + row * 0.62f + line * 0.8f, line / 2f, line / 2f, paint);
                }
            }
            nextFrame();
        }
    }

    static void placeholders(RecyclerView list, TextView status) {
        Ui.LangTextView s = (Ui.LangTextView) status;
        s.placeholders = new Placeholders(list, s);
        list.setBackground(s.placeholders);
    }

    /** Buffering ring in the middle of the picture. */
    static void showBuffering(PlayerView view) {
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        View bar = view.findViewById(androidx.media3.ui.R.id.exo_buffering);
        if (bar instanceof ProgressBar) {
            ((ProgressBar) bar).setIndeterminateTintList(ColorStateList.valueOf(Ui.accent(view.getContext())));
        }
    }
}
