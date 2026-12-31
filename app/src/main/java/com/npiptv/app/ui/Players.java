package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.upstream.DefaultAllocator;

import com.npiptv.app.App;
import com.npiptv.app.data.Store;

public final class Players {
    private Players() {}

    public static final class Item {
        public String url = "";
        public String altUrl = "";
        public String title = "";
        public String subtitle = "";
        public String logo = "";
        public boolean live;
        public String key = "";
        public String type = "";
        public String id = "";
        public String ext = "mp4";
        public long startAt;
        public String epgId = "";
        public String categoryId = "";
        /** Category ids the zapper must skip (hidden / parental). */
        public String[] blockedGroups = new String[0];
        /** Episodes: the player looks up the next one in this series. */
        public String seriesId = "";
        /** Skip the mini player (used when the mini player already failed). */
        public boolean full;
        /** Where playback started: "", "home", "live", "guide" or "favorites". Controls BACK. */
        public String origin = "";
        /** The football match it was chosen for, for the match clock. */
        public String matchTitle = "";
        public long matchStart;
    }

    /**
     * The RAM buffer of both players. A channel starts at one second: a live stream sends its picture
     * in real time, so every extra second here is a second of black screen at each channel change.
     * After a stall more is gathered. The byte limit is a hard heap ceiling (time is not put before
     * size); loading goes on to the user's choice, also while paused.
     */
    static DefaultLoadControl buffer(boolean live) {
        int maxMs = 30_000, bytes = 64 * 1024 * 1024;
        try {
            maxMs = App.get().store.bufferMs();
            bytes = App.get().store.bufferTargetBytes();
        } catch (Exception ignored) {}
        return new DefaultLoadControl.Builder()
                .setAllocator(new DefaultAllocator(true, 256 * 1024))
                // A film is loaded without breaks (min = max). With a lower minimum the loader rests until almost
                // nothing is left, and by then the server has dropped the connection.
                .setBufferDurationsMs(live ? Math.min(maxMs / 2, 5_000) : maxMs, maxMs, live ? 1000 : 1500, live ? 3000 : 5000)
                .setTargetBufferBytes(bytes)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();
    }

    private static boolean unlocked;

    /** Runs at once, or after the PIN when the lock is on. */
    static void whenUnlocked(final Context c, final Runnable go) {
        if (Store.get(c).parentalEnabled() && !unlocked) {
            Dialogs.prompt(c, Lang.t("Enter PIN"), Lang.t("PIN code"), true, new Dialogs.TextOk() {
                @Override public void ok(String value) {
                    if (Store.get(c).checkPin(value)) {
                        unlocked = true;
                        go.run();
                    } else {
                        Dialogs.info(c, Lang.t("Wrong PIN"), Lang.t("The PIN code is not correct."));
                    }
                }
            });
            return;
        }
        go.run();
    }

    public static void open(final Context c, final Item it) {
        whenUnlocked(c, new Runnable() {
            @Override public void run() { start(c, it); }
        });
    }

    private static void start(Context c, Item it) {
        // Live channels start in the in-app mini player first. Selecting the
        // same channel again (or tapping the mini player) opens fullscreen.
        if (it != null && it.live && !it.full && c instanceof android.app.Activity) {
            if (!MiniPlayer.isShowing(it.id, it.key)) {
                if (MiniPlayer.show((android.app.Activity) c, it)) return;
            }
        }
        if (it != null && it.live) MiniPlayer.handOver(it.url);
        Intent i = new Intent(c, PlayerActivity.class);
        i.putExtra("url", it.url);
        i.putExtra("altUrl", it.altUrl);
        i.putExtra("title", it.title);
        i.putExtra("subtitle", it.subtitle);
        i.putExtra("logo", it.logo);
        i.putExtra("live", it.live);
        i.putExtra("key", it.key);
        i.putExtra("type", it.type);
        i.putExtra("id", it.id);
        i.putExtra("ext", it.ext);
        i.putExtra("startAt", it.startAt);
        i.putExtra("seriesId", it.seriesId);
        i.putExtra("channelId", it.live ? it.id : "");
        i.putExtra("channelName", it.live ? it.title : "");
        i.putExtra("epgId", it.epgId == null ? "" : it.epgId);
        i.putExtra("categoryId", it.categoryId == null ? "" : it.categoryId);
        i.putExtra("blocked_groups", it.blockedGroups == null ? new String[0] : it.blockedGroups);
        i.putExtra("origin", it.origin == null ? "" : it.origin);
        i.putExtra("matchTitle", it.matchTitle);
        i.putExtra("matchStart", it.matchStart);
        i.addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION);   // not "leaving the app": no small window
        c.startActivity(i);
    }
}
