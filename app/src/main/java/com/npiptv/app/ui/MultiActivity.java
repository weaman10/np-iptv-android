package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import com.npiptv.app.App;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Store;

import java.util.ArrayList;
import java.util.List;

/** Two to four channels at once. The marked picture has the sound; OK on it opens its choices. */
public final class MultiActivity extends Activity {
    private static final int MAX = 4;
    private static final AudioAttributes MOVIE = new AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build();
    /** Handed over in memory: an address holds the login and does not belong in an Intent. */
    private static Players.Item first;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<Tile> tiles = new ArrayList<>();
    private FrameLayout grid;
    private View add;
    private Tile active;
    private boolean started;
    /** Streams the account allows at once, 0 = not known. */
    private int allowed;

    public static void open(final Context c, final Players.Item item) {
        Players.whenUnlocked(c, new Runnable() {
            @Override public void run() {
                if (MiniPlayer.isVisible()) MiniPlayer.stop();
                first = item;
                c.startActivity(new Intent(c, MultiActivity.class));
            }
        });
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        grid = new FrameLayout(this) {
            @Override protected void onSizeChanged(int w, int height, int ow, int oh) {
                super.onSizeChanged(w, height, ow, oh);
                h.post(new Runnable() { @Override public void run() { arrange(); } });
            }
        };
        grid.setBackgroundColor(0xFF000000);
        setContentView(grid);
        TextView plus = Ui.text(this, Lang.t("+  Add channel"), 18, Ui.TEXT, true);
        plus.setGravity(Gravity.CENTER);
        plus.setBackground(Ui.stateBg(this, Ui.BG_SOFT, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
        Ui.focusable(plus);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pick(null); }
        });
        add = plus;
        grid.addView(add);
        if (first == null) { finish(); return; }   // the process was restarted
        tiles.add(new Tile(first));
        first = null;
        App.get().bg(new App.Job<Integer>() {
            @Override public Integer run() throws Exception {
                Source s = App.get().source;
                return s == null ? 0 : s.maxConnections();
            }
        }, new App.Done<Integer>() {
            @Override public void done(Integer value, Exception e) { allowed = value == null ? 0 : value; }
        });
        arrange();
        add.requestFocus();
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        open = this;
        App.multiOpen = true;
        for (Tile t : tiles) t.play();
        if (active == null && !tiles.isEmpty()) activate(tiles.get(0));
    }

    private static MultiActivity open;

    /** The sleep timer. */
    static void close() { if (open != null) open.finish(); }

    /** Nothing streams behind another app or the large player. */
    @Override protected void onStop() {
        super.onStop();
        started = false;
        if (open == this) { open = null; App.multiOpen = false; }
        for (Tile t : tiles) t.release();
    }

    @Override public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    /** One or two side by side, otherwise two rows; the free place holds "Lägg till". */
    private void arrange() {
        int n = tiles.size(), w = grid.getWidth(), height = grid.getHeight();
        if (w == 0 || n == 0) return;
        boolean plus = n % 2 == 1;
        add.setVisibility(plus ? View.VISIBLE : View.GONE);
        int cw = w / 2, ch = n + (plus ? 1 : 0) <= 2 ? cw * 9 / 16 : height / 2;
        int top = n + (plus ? 1 : 0) <= 2 ? (height - ch) / 2 : 0;
        for (int i = 0; i < n + (plus ? 1 : 0); i++) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(cw, ch);
            lp.leftMargin = i % 2 * cw;
            lp.topMargin = top + i / 2 * ch;
            (i < n ? tiles.get(i).box : add).setLayoutParams(lp);
        }
    }

    private void activate(Tile t) {
        active = t;
        // The others let go of the sound first, then the marked one takes it.
        for (Tile o : tiles) if (o != t) o.sound(false);
        t.sound(true);
    }

    private void pick(final Tile change) {
        ChannelPicker.pick(this, change == null ? Lang.t("Add alongside") : Lang.t("Replace ") + change.item.title,
                new ChannelPicker.Picked() {
            @Override public void picked(final Models.Channel ch) {
                if (change != null) { change.set(Openers.item(ch)); return; }
                if (allowed == 0 || tiles.size() < allowed) { addTile(ch); return; }
                Dialogs.confirm(MultiActivity.this, Lang.t("The account allows ") + allowed
                                + (allowed == 1 ? Lang.t(" stream") : Lang.n(allowed, " streams")) + Lang.t(" at the same time"),
                        Lang.t("One more channel may make the provider stop another. Try anyway?"), new Runnable() {
                    @Override public void run() { addTile(ch); }
                });
            }
        });
    }

    private void addTile(Models.Channel ch) {
        if (tiles.size() >= MAX || isFinishing()) return;
        Tile t = new Tile(Openers.item(ch));
        tiles.add(t);
        arrange();
        if (started) t.play();
        t.box.requestFocus();
        activate(t);
    }

    private void remove(Tile t) {
        t.release();
        grid.removeView(t.box);
        tiles.remove(t);
        if (tiles.isEmpty()) { finish(); return; }
        arrange();
        tiles.get(0).box.requestFocus();
        activate(tiles.get(0));
    }

    private void menu(final Tile t) {
        final String big = Lang.t("Full screen"), change = Lang.t("Change channel"), more = Lang.t("Add channel"), retry = Lang.t("Try again"), gone = Lang.t("Remove");
        List<String> items = new ArrayList<>();
        if (t.failed) items.add(retry);
        items.add(big);
        items.add(change);
        if (tiles.size() < MAX) items.add(more);
        items.add(gone);
        final String leave = Lang.t("Close all");
        if (!Ui.isTelevision(this)) items.add(leave);   // no BACK key in full screen
        Dialogs.choose(this, t.item.title, items.toArray(new String[0]), new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (value.equals(retry)) t.set(t.item);
                else if (value.equals(change)) MultiActivity.this.pick(t);
                else if (value.equals(more)) MultiActivity.this.pick(null);
                else if (value.equals(gone)) remove(t);
                else if (value.equals(leave)) finish();
                else {
                    t.item.full = true;
                    t.item.origin = "multi";   // BACK comes back here
                    // The account's streams are free before the large picture asks for one.
                    for (Tile o : tiles) o.release();
                    Players.open(MultiActivity.this, t.item);
                }
            }
        });
    }

    private final class Tile {
        final FrameLayout box = new FrameLayout(MultiActivity.this);
        final PlayerView view = new PlayerView(MultiActivity.this);
        final TextView label;
        Players.Item item;
        ExoPlayer player;
        boolean failed;
        private int tries;
        private List<String> urls = new ArrayList<>();

        Tile(Players.Item it) {
            item = it;
            int edge = Ui.dp(MultiActivity.this, 3);
            box.setPadding(edge, edge, edge, edge);
            view.setUseController(false);
            view.setFocusable(false);
            Busy.showBuffering(view);
            box.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            label = Ui.text(MultiActivity.this, "", 13, Ui.TEXT, true);
            label.setBackgroundColor(0xAA000000);
            Ui.pad(label, 10, 4, 10, 4);
            box.addView(label, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START));
            box.setFocusable(true);
            if (android.os.Build.VERSION.SDK_INT >= 26) box.setDefaultFocusHighlightEnabled(false);   // tints the picture
            box.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean has) {
                    if (has) activate(Tile.this);
                    paint();
                }
            });
            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (active == Tile.this) menu(Tile.this);
                    else activate(Tile.this);   // touch: the first tap moves the sound
                }
            });
            grid.addView(box);
            paint();
        }

        private void paint() {
            box.setBackgroundColor(active != this ? 0xFF000000 : box.hasFocus() ? Ui.accent(MultiActivity.this) : Ui.LINE);
            if (!failed) label.setText((active == this ? "♪  " : "") + item.title);
        }

        void sound(boolean on) {
            if (player != null) {
                player.setAudioAttributes(MOVIE, on);
                player.setVolume(on ? 1f : 0f);
            }
            paint();
        }

        void set(Players.Item it) {
            release();
            item = it;
            if (started) play();
            paint();
        }

        void release() {
            h.removeCallbacks(again);
            view.setPlayer(null);
            if (player != null) player.release();
            player = null;
        }

        private final Runnable again = new Runnable() {
            @Override public void run() {
                if (player == null || urls.isEmpty()) return;
                player.setMediaItem(MediaItem.fromUri(urls.get(tries % urls.size())));
                player.prepare();
            }
        };

        void play() {
            release();
            failed = false;
            tries = 0;
            Store store = App.get().store;
            urls = store.hostUrls(item.id, item.url);
            if (item.altUrl != null && !item.altUrl.isEmpty()) urls.add(Math.min(1, urls.size()), item.altUrl);
            player = new ExoPlayer.Builder(MultiActivity.this, new Renderers(MultiActivity.this, true))
                    // Four pictures share the memory one normally has.
                    .setLoadControl(new DefaultLoadControl.Builder().setBufferDurationsMs(5000, 15_000, 1500, 3000)
                            .setTargetBufferBytes(store.bufferTargetBytes() / MAX)
                            .setPrioritizeTimeOverSizeThresholds(false).build())
                    .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultHttpDataSource.Factory()
                            .setUserAgent("NPIPTV/1.0 (Android)").setConnectTimeoutMs(8000).setReadTimeoutMs(15_000)
                            .setAllowCrossProtocolRedirects(true))
                            // The next address comes soon enough by itself.
                            .setLoadErrorHandlingPolicy(new androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(1)))
                    .build();
            // A quarter of the screen needs no more, where the stream has a choice.
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setMaxVideoSize(1280, 720).build());
            player.addListener(new Player.Listener() {
                @Override public void onPlayerError(PlaybackException e) { broke(e); }
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_READY) { tries = 0; failed = false; paint(); }
                    if (state == Player.STATE_ENDED) broke(null);
                }
            });
            view.setPlayer(player);
            sound(active == this);
            again.run();
            player.setPlayWhenReady(true);
        }

        private void broke(PlaybackException e) {
            boolean decoder = e != null && e.errorCode >= PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                    && e.errorCode < PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED;
            if (!decoder && ++tries < urls.size() + 2) { h.postDelayed(again, 1500); return; }
            failed = true;
            int max = allowed;
            label.setText(item.title + (decoder ? Lang.t(": the device cannot handle more pictures at once")
                    : max > 0 && tiles.size() > max ? Lang.t(": the account only allows ") + max + (max == 1 ? Lang.t(" stream") : Lang.n(max, " streams")) + Lang.t(" at the same time")
                    : Lang.t(": does not answer")));
        }
    }
}
