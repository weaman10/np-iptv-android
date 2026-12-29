package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.npiptv.app.App;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.data.HealthText;
import com.npiptv.app.data.Models;

import java.util.ArrayList;
import java.util.List;

/** Channel actions for long OK / MENU on a channel row. */
public final class ChannelMenu {
    private ChannelMenu() {}

    public static final String TEST = Lang.t("Test the channel");
    public static final String ARCHIVE = Lang.t("Earlier programmes…");
    public static final String MULTI = Lang.t("Several channels at once…");
    public static final String LINK = Lang.t("Use for a match…");
    public static final String FAV_ADD = Lang.t("Add to favourites");
    public static final String FAV_REMOVE = Lang.t("Remove from favourites");
    public static final String NUMBER = Lang.t("Own channel number…");
    public static final String MOVE = Lang.t("Move up or down…");
    public static final String HIDE = Lang.t("Hide the channel");
    private static final long TEST_POLL_MS = 500;
    private static final long TEST_MAX_MS = 45000;

    public static void show(Context c, Models.Channel ch, Runnable changed, Runnable hide) {
        show(c, ch, changed, hide, null);
    }

    /** move = starts moving the row, null where the list has no order of its own. */
    public static void show(final Context c, final Models.Channel ch,
                            final Runnable changed, final Runnable hide, final Runnable move) {
        if (c == null || ch == null) return;
        boolean fav = false;
        try { fav = App.get().store.favoriteIds("live").contains(ch.id); } catch (Exception ignored) {}
        List<String> items = new ArrayList<>();
        items.add(TEST);
        if (ch.archive) items.add(ARCHIVE);
        items.add(MULTI);
        items.add(LINK);
        items.add(fav ? FAV_REMOVE : FAV_ADD);
        if (fav && App.get().store.ownNumbersOn()) items.add(NUMBER);
        if (move != null) items.add(MOVE);
        if (hide != null) items.add(HIDE);
        Dialogs.choose(c, ch.name, items.toArray(new String[0]), new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (TEST.equals(value)) testChannel(c, ch, changed);
                else if (ARCHIVE.equals(value)) Archive.list(c, ch);
                else if (MULTI.equals(value)) MultiActivity.open(c, Openers.item(ch));
                else if (LINK.equals(value)) MatchPicker.pick(c, ch, changed);
                else if (FAV_ADD.equals(value) || FAV_REMOVE.equals(value)) {
                    try { App.get().store.toggleFavorite("live", ch.id); } catch (Exception ignored) {}
                    if (changed != null) changed.run();
                } else if (NUMBER.equals(value)) askNumber(c, ch, changed);
                else if (MOVE.equals(value) && move != null) move.run();
                else if (HIDE.equals(value) && hide != null) hide.run();
            }
        });
    }

    private static void askNumber(final Context c, final Models.Channel ch, final Runnable changed) {
        Dialogs.promptOptional(c, NUMBER.replace("…", ""), Lang.t("1–99999  (empty = no number)"),
                App.get().store.ownNumbers().get(ch.id), true, new Dialogs.TextOk() {
            @Override public void ok(String value) {
                String number = value.replaceFirst("^0+", "");
                if (!value.isEmpty() && !number.matches("[0-9]{1,5}")) {
                    Dialogs.info(c, Lang.t("Not saved"), Lang.t("The number must be between 1 and 99999."));
                    return;
                }
                App.get().store.setOwnNumber(ch.id, number);
                if (changed != null) changed.run();
            }
        });
    }

    private static boolean destroyed(Context c) {
        return c instanceof Activity
                && (((Activity) c).isFinishing() || ((Activity) c).isDestroyed());
    }

    private static void testChannel(final Context c, final Models.Channel ch,
                                    final Runnable changed) {
        if (destroyed(c)) return;
        final HealthTest test = HealthTest.get(c);
        if (test.isRunning()) {
            Dialogs.info(c, Lang.t("Channel test"), Lang.t("A test is already running. Cancel it first in Channel test."));
            return;
        }
        if (MiniPlayer.isVisible()) MiniPlayer.stop();
        List<Models.Channel> one = new ArrayList<>();
        one.add(ch);
        if (!test.startSubset(one)) {
            Dialogs.info(c, Lang.t("Channel test"), Lang.t("A test is already running. Cancel it first in Channel test."));
            return;
        }
        if (destroyed(c)) { test.stop(); return; }
        Toast.makeText(c, Lang.t("Testing ") + ch.name + " …", Toast.LENGTH_SHORT).show();
        final Handler handler = new Handler(Looper.getMainLooper());
        final long deadline = System.currentTimeMillis() + TEST_MAX_MS;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (destroyed(c)) return;
                HealthTest t = HealthTest.get(c);
                long left = deadline - System.currentTimeMillis();
                if (t.isRunning() && left > 0) {
                    handler.postDelayed(this, Math.min(TEST_POLL_MS, Math.max(50, left)));
                    return;
                }
                if (t.isRunning()) t.stop();
                // After a timeout the stored result is an older one.
                HealthTest.Result r = left <= 0 ? null : t.get(ch.id);
                String text = r == null
                        ? (left <= 0 ? Lang.t("No answer within 45 s.") : Lang.t("No result."))
                        : HealthText.resultText(ch.name, r.state, r.label(), r.ms);
                Dialogs.info(c, Lang.t("Channel test"), text);
                if (changed != null) changed.run();
            }
        }, TEST_POLL_MS);
    }
}
