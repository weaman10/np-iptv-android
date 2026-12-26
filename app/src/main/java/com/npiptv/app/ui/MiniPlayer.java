package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import com.npiptv.app.App;
import com.npiptv.app.data.Util;
import com.npiptv.app.data.Store;
import com.npiptv.app.data.HostPlan;

import android.app.Activity;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

/** Small in-app live preview shown while browsing after backing out of the player. */
public final class MiniPlayer {
    private static Players.Item pending;
    private static MiniPlayer instance;
    private static Activity host;
    private static FrameLayout parent;

    private final Activity activity;
    private final Players.Item item;
    private final FrameLayout box;
    private ExoPlayer player;
    private PlayerView playerView;
    private boolean triedAlt;
    private TextView expand, close;
    /** Where the remote was before it went into the mini player. */
    private View before;

    private MiniPlayer(Activity a, FrameLayout parent, Players.Item it) {
        activity = a;
        item = it;
        box = new FrameLayout(a);
        box.setBackground(Ui.stateBg(a, 0xE6000000, 0xE6000000, 12, Ui.LINE, 1));
        // Inset the video so the 2 dp focus ring of the background stays visible.
        int ring = Ui.dp(a, 3);
        box.setPadding(ring, ring, ring, ring);
        box.setElevation(Ui.dp(a, 12));
        // Touch only: a focusable box would hide its own buttons from the remote.
        box.setClickable(true);
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Players.open(activity, item); }
        });

        playerView = new PlayerView(a);
        playerView.setKeepScreenOn(true);
        playerView.setUseController(false);
        Busy.showBuffering(playerView);
        playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        box.addView(playerView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout top = Ui.row(a, 6);
        top.setBackgroundColor(0x99000000);
        Ui.pad(top, 8, 4, 4, 4);
        TextView title = Ui.text(a, it.title == null ? "" : it.title, 10, Ui.TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (Ui.isTelevision(a) || !parent.isInTouchMode()) {
            top.addView(Ui.text(a, Lang.t("Back closes"), 9, Ui.DIM, false));
        }
        expand = tinyButton(a, "⛶");
        expand.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Players.open(activity, item);
            }
        });
        top.addView(expand);
        close = tinyButton(a, "×");
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { stop(); }
        });
        top.addView(close);
        View.OnKeyListener keys = new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, KeyEvent e) {
                boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
                if (!left && !right && code != KeyEvent.KEYCODE_DPAD_UP
                        && code != KeyEvent.KEYCODE_DPAD_DOWN) return false;
                if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
                if (left && v == close) return expand.requestFocus();
                if (right) return close.requestFocus();
                return giveBack();   // false = the usual search for the nearest button
            }
        };
        expand.setOnKeyListener(keys);
        close.setOnKeyListener(keys);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.TOP;
        box.addView(top, tlp);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Ui.dp(a, 300), Ui.dp(a, 188));
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = Ui.dp(a, 16);
        lp.bottomMargin = Ui.dp(a, 16);
        // The keyboard on a phone leaves so little height that the box would cover the search field.
        box.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                int height = ((View) v.getParent()).getHeight();
                v.setTranslationX(height < Ui.dp(v.getContext(), 260) ? 10_000 : 0);
            }
        });
        parent.addView(box, lp);
        play();
    }

    private static TextView tinyButton(Activity a, String label) {
        TextView t = Ui.text(a, label, 13, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        Ui.pad(t, 10, 5, 10, 5);
        t.setBackground(Ui.ringBg(a, 0x33FFFFFF, Ui.CARD_FOCUS, 6, 0));
        Ui.focusable(t);
        return t;
    }

    private String playUrl;

    private void replay(String url) {
        playUrl = url;   // a reconnect or the big player goes on with the address that is playing
        long at = item.live ? 0 : player.getCurrentPosition();
        player.setMediaItem(MediaItem.fromUri(url));
        player.prepare();
        if (at > 0) player.seekTo(at);
    }

    private int tries;
    private long readyAt;

    /** A live channel that ended or broke is opened again a few times before the window gives up. */
    private boolean again() {
        if (!item.live) return false;
        if (readyAt > 0 && android.os.SystemClock.uptimeMillis() - readyAt > 20_000) { tries = 0; triedAlt = false; }
        readyAt = 0;
        if (++tries > 5) return false;
        showHint(Lang.t("Reconnecting…"));
        box.postDelayed(new Runnable() {
            @Override public void run() { if (instance == MiniPlayer.this && player != null) replay(playUrl); }
        }, 1500L * tries);
        return true;
    }

    private Player.Listener listener;

    /* A channel that is playing moves between the small window and the full screen with its connection. */
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static ExoPlayer handed;
    private static String handedFor;
    /** The address the moved player really plays (perhaps on another host). */
    static String handedUrl;
    private static final Runnable NOBODY_CAME = new Runnable() {
        @Override public void run() { take(null); }
    };

    /** Leaves a player without view and listeners to the window that opens now. {@code url} is the channel's. */
    static void hand(ExoPlayer p, String url, String playing) {
        take(null);
        handed = p;
        handedFor = url;
        handedUrl = playing;
        MAIN.postDelayed(NOBODY_CAME, 5000);
    }

    /** The player left for this channel, or null; one left for something else is closed. */
    static ExoPlayer take(String url) {
        MAIN.removeCallbacks(NOBODY_CAME);
        ExoPlayer p = handed;
        handed = null;
        if (p == null || url != null && url.equals(handedFor) && usable(p)) return p;
        p.release();
        return null;
    }

    static boolean usable(ExoPlayer p) {
        int s = p.getPlaybackState();
        return p.getPlayerError() == null && (s == Player.STATE_READY || s == Player.STATE_BUFFERING);
    }

    /** The full screen opens for this channel: it takes over the stream when it is the one shown here. */
    static void handOver(String url) {
        MiniPlayer m = instance;
        if (m == null || m.player == null || !m.item.live || !m.item.url.equals(url) || !usable(m.player)) return;
        m.playerView.setPlayer(null);
        m.player.removeListener(m.listener);
        hand(m.player, url, m.playUrl);
        m.player = null;
    }

    private void play() {
        if (item == null || item.url == null || item.url.isEmpty()) return;
        final Store store = App.get().store;
        final String hostKey = item.live ? item.id : item.key;
        final java.util.List<String> hosts = store.hostUrls(hostKey, item.url);
        ExoPlayer given = take(item.url);
        playUrl = given != null ? handedUrl : hosts.get(0);
        hosts.remove(playUrl);
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent("NPIPTV/1.0 (Android)")
                .setConnectTimeoutMs(hosts.isEmpty() ? 15000 : 6000)
                .setReadTimeoutMs(20000)
                .setAllowCrossProtocolRedirects(true);
        player = given != null ? given : new ExoPlayer.Builder(activity, new Renderers(activity, item.live))
                .setLoadControl(Players.buffer(item.live))
                .setMediaSourceFactory(new DefaultMediaSourceFactory(
                        item.live ? http : com.npiptv.app.data.MediaCache.wrap(activity, http))
                        // Fewer repeats of the same address when there is another host to ask.
                        .setLoadErrorHandlingPolicy(new androidx.media3.exoplayer.upstream
                                .DefaultLoadErrorHandlingPolicy(hosts.isEmpty() ? -1 : 1)))
                .build();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        playerView.setPlayer(player);
        player.addListener(listener = new Player.Listener() {
            @Override public void onPlayerError(PlaybackException e) {
                String base = Util.hostOf(playUrl);
                boolean down = HostPlan.down(e, PlayerActivity.httpCode(e));
                // The other format on the same host first, then the next host. This happens inside
                // the small window: the mini player never takes over the screen or the focus.
                if (!triedAlt && item.altUrl != null && !item.altUrl.isEmpty() && !(down && !hosts.isEmpty())) {
                    triedAlt = true;
                    showHint(Lang.t("Trying another host…"));
                    replay(base.equalsIgnoreCase(Util.hostOf(item.url)) ? item.altUrl : Util.swapHost(item.altUrl, base));
                    return;
                }
                if (!hosts.isEmpty()) {
                    if (down) store.markHostBad(base);
                    triedAlt = false;
                    showHint(Lang.t("Switching host…"));
                    replay(hosts.remove(0));
                    return;
                }
                if (!again()) showHint(Lang.t("Could not play – press ⛶ for full screen"));
            }

            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED && item.live && !again()) showHint(Lang.t("The broadcast was interrupted – press ⛶ for full screen"));
                if (state != Player.STATE_READY) return;
                readyAt = android.os.SystemClock.uptimeMillis();
                showHint("");
                store.hostWorked(hostKey, item.url, playUrl);
            }
        });
        if (given != null) {
            if (player.getPlaybackState() == Player.STATE_READY) readyAt = android.os.SystemClock.uptimeMillis();
            player.setPlayWhenReady(true);
            return;
        }
        player.setMediaItem(MediaItem.fromUri(playUrl));
        player.prepare();
        if (item.startAt > 3000) player.seekTo(item.startAt);
        player.setPlayWhenReady(true);
    }

    private TextView hint;

    private void showHint(String text) {
        try {
            if (hint == null) {
                hint = Ui.text(activity, "", 10, Ui.TEXT, true);
                hint.setGravity(Gravity.CENTER);
                hint.setBackgroundColor(0xAA000000);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.gravity = Gravity.BOTTOM;
                box.addView(hint, lp);
            }
            hint.setText(text == null ? "" : text);
            hint.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
        } catch (Exception ignored) {}
    }

    public static void setPending(Players.Item it) { pending = it; }

    public static void attach(Activity a, FrameLayout parentView) {
        host = a;
        parent = parentView;
        if (pending == null) return;
        Players.Item p = pending;
        pending = null;
        if (p.url == null || p.url.trim().isEmpty()) return;
        stop();
        instance = new MiniPlayer(a, parent, p);
    }

    public static boolean isVisible() { return instance != null; }

    /** RIGHT at the right edge of the page: into the mini player, first on ×. */
    static boolean enter(View from) {
        if (instance == null || instance.close.hasFocus() || instance.expand.hasFocus()) return false;
        instance.before = from;
        return instance.close.requestFocus();
    }

    /** Back to where the remote was. */
    private boolean giveBack() {
        return before != null && before.isAttachedToWindow() && before.isShown() && before.requestFocus();
    }

    /** Runs the test, but first offers to close the channel that takes the account's stream. */
    static void askStop(android.content.Context c, final Runnable then) {
        if (instance == null) { then.run(); return; }
        Dialogs.choose(c, Lang.t("A channel is playing"), new String[]{
                Lang.t("Close the channel and start the test"), Lang.t("Let it play (the test runs slower or waits)")
        }, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index == 0) stop();
                then.run();
            }
        });
    }

    /** Starts (or replaces) the in-app mini player. Returns false if no host root. */
    public static boolean show(Activity a, Players.Item it) {
        FrameLayout root = host == a ? parent : null;
        if (root == null || it == null || it.url == null || it.url.trim().isEmpty()) return false;
        stop();
        instance = new MiniPlayer(a, root, it);
        return true;
    }

    public static boolean isShowing(String id, String key) {
        if (instance == null || instance.item == null) return false;
        if (id != null && !id.isEmpty() && id.equals(instance.item.id)) return true;
        return key != null && !key.isEmpty() && key.equals(instance.item.key);
    }

    public static void pause() {
        if (instance != null && instance.player != null) {
            instance.player.setPlayWhenReady(false);
        }
    }

    public static void stop() {
        if (instance == null) return;
        // Hand focus back to the list before the box goes, so it never lands on nothing.
        View b = instance.box;
        if (b.hasFocus() && !instance.giveBack()) {
            int[] dirs = {View.FOCUS_LEFT, View.FOCUS_UP, View.FOCUS_BACKWARD};
            for (int dir : dirs) {
                View from = b.findFocus() != null ? b.findFocus() : b;
                View next = from.focusSearch(dir);
                if (next != null && !isInside(next, b) && next.requestFocus()) break;
            }
        }
        if (instance.playerView != null) instance.playerView.setPlayer(null);
        if (instance.player != null) {
            instance.player.release();
            instance.player = null;
        }
        if (instance.box.getParent() instanceof ViewGroup) {
            ((ViewGroup) instance.box.getParent()).removeView(instance.box);
        }
        instance = null;
    }

    private static boolean isInside(View v, View root) {
        for (View p = v; p != null; ) {
            if (p == root) return true;
            android.view.ViewParent vp = p.getParent();
            p = vp instanceof View ? (View) vp : null;
        }
        return false;
    }
}
