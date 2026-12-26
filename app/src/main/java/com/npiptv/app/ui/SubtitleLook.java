package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.graphics.Color;

import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.SubtitleView;

import com.npiptv.app.App;

/** Size, colour and background of subtitles. Picture based texts (DVB, PGS) only follow the size. */
final class SubtitleLook {
    private SubtitleLook() {}

    static final String[] PARTS = {"size", "color", "back"};
    static final String[] NAMES = {Lang.t("Size"), Lang.t("Colour"), Lang.t("Background")};
    static final String[][] CHOICES = {{Lang.t("Small"), "Normal", Lang.t("Large"), Lang.t("Extra large")}, {Lang.t("White"), Lang.t("Yellow"), Lang.t("Light grey")},
            {Lang.t("None, with outline"), Lang.t("Transparent"), Lang.t("Black")}};
    private static final int[] DEFAULT = {1, 0, 1};
    private static final float[] SIZE = {0.042f, 0.0533f, 0.07f, 0.09f};
    private static final int[] COLOR = {0xFFFFFFFF, 0xFFFFE14D, 0xFFC8CDD2};

    private static int saved(int part) { return Math.min(CHOICES[part].length - 1, App.get().store.subtitleLook(PARTS[part])); }

    private static boolean own() { return saved(0) >= 0 || saved(1) >= 0 || saved(2) >= 0; }

    private static int index(int part) { return saved(part) < 0 ? DEFAULT[part] : saved(part); }

    static String value(int part) { return own() ? CHOICES[part][index(part)] : Lang.t("As the TV"); }

    static void apply(SubtitleView v) {
        v.setApplyEmbeddedStyles(!own());
        v.setApplyEmbeddedFontSizes(!own());
        if (!own()) { v.setUserDefaultStyle(); v.setUserDefaultTextSize(); return; }
        int back = index(2);
        v.setFractionalTextSize(SIZE[index(0)]);
        v.setStyle(new CaptionStyleCompat(COLOR[index(1)], back == 0 ? Color.TRANSPARENT : back == 1 ? 0x99000000 : Color.BLACK,
                Color.TRANSPARENT, back == 0 ? CaptionStyleCompat.EDGE_TYPE_OUTLINE : CaptionStyleCompat.EDGE_TYPE_NONE,
                Color.BLACK, null));
    }

    /** The choices for one part, "Som TV:n" last. {@code changed} runs after a pick. */
    static void choose(Context c, final int part, final Runnable changed, Runnable closed) {
        String[] labels = java.util.Arrays.copyOf(CHOICES[part], CHOICES[part].length + 1);
        labels[labels.length - 1] = Lang.t("As the TV (all)");
        int at = own() ? index(part) : labels.length - 1;
        labels[at] = "✓ " + labels[at];
        Dialogs.choose(c, Lang.t("Subtitle style: ") + NAMES[part].toLowerCase(java.util.Locale.ROOT), labels, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                boolean tv = index == CHOICES[part].length;
                if (tv) for (String p : PARTS) App.get().store.setSubtitleLook(p, -1);
                else App.get().store.setSubtitleLook(PARTS[part], index);
                changed.run();
            }
        }, closed);
    }
}
