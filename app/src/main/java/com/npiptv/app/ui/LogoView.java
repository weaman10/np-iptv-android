package com.npiptv.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.npiptv.app.data.Util;

/** Logo with an always-visible initials fallback. */
public class LogoView extends FrameLayout {
    private final ImageView image;
    private final TextView fallback;
    private final int radius;
    private final int targetPx;
    /** One reusable background per tint, so scrolling does not allocate. */
    private final android.graphics.drawable.GradientDrawable[] tints =
            new android.graphics.drawable.GradientDrawable[COLORS.length];

    private static final int[][] COLORS = {
            {0xFF1E3A5F, 0}, {0xFF3A2E5F, 0}, {0xFF1E4A3E, 0},
            {0xFF4A2E2E, 0}, {0xFF2E3A4A, 0}, {0xFF4A3E1E, 0}
    };

    public LogoView(Context c, int widthDp, int heightDp, int radiusDp) {
        super(c);
        radius = radiusDp;
        int longest = Math.max(widthDp, heightDp);
        targetPx = longest > 0 ? Ui.dp(c, longest) : 512;
        setClipToOutline(true);
        setBackground(Ui.shape(COLORS[0][0], radiusDp, c, 0, 0));

        image = new ImageView(c);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        addView(image, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        fallback = Ui.text(c, "?", 18, 0xCCFFFFFF, true);
        fallback.setGravity(Gravity.CENTER);
        fallback.setSingleLine(true);
        addView(fallback, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        if (widthDp > 0 || heightDp > 0) {
            setLayoutParams(new FrameLayout.LayoutParams(
                    widthDp > 0 ? Ui.dp(c, widthDp) : LayoutParams.MATCH_PARENT,
                    heightDp > 0 ? Ui.dp(c, heightDp) : LayoutParams.MATCH_PARENT));
        }
    }

    public void setImage(String url, String name) {
        fallback.setText(Util.initials(name));
        int slot = tintSlot(name);
        android.graphics.drawable.GradientDrawable bg = tints[slot];
        if (bg == null) {
            bg = Ui.shape(COLORS[slot][0], radius, getContext(), 0x22FFFFFF, 0);
            tints[slot] = bg;
        }
        setBackground(bg);
        if (url == null || url.trim().isEmpty()) {
            Images.load(image, "", null);   // also forgets a logo still on its way
            fallback.setAlpha(1f);
            return;
        }
        fallback.setAlpha(1f);
        Images.load(image, url, targetPx, new Runnable() {
            @Override public void run() { fallback.setAlpha(0f); }
        });
    }

    public ImageView image() { return image; }

    private static int tintSlot(String name) {
        int hash = name == null ? 0 : Math.abs(name.hashCode());
        return hash % COLORS.length;
    }
}
