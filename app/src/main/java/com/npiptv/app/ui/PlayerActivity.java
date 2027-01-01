package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.Epg;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.data.HostPlan;
import com.npiptv.app.data.MediaCache;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Prefetch;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Store;
import com.npiptv.app.data.Util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Full-screen player with a TiviMate-like info and track panel. */
public class PlayerActivity extends Activity {
    private ExoPlayer player;
    private PlayerView playerView;

    private FrameLayout root;
    private View overlay;
    private LogoView logoView;
    private TextView title, subtitle, programTitle, programTimes, liveBadge;
    private TextView status, error, playBtn, audioBtn, subBtn, recentBtn, liveEdgeBtn;
    private int bufferMaxMs = 30_000;
    /** Quality, resolution, frame rate, speed, buffer and delay, at the top right. */
    private final TextView[] stats = new TextView[8];
    /** Shown with their names after "Mer". */
    private final List<TextView> extras = new ArrayList<>();
    private TextView moreBtn, liveRewindBtn;
    private boolean moreOpen;
    private View healthDot, topBar, bottomBar;
    private volatile long loadedBytes;
    private long lastBytes, lastStatsAt, measuredBitrate;
    private TextView rewindBtn, forwardBtn, aspectBtn, hostBtn, nextBtn, sleepBtn, restartBtn, introBtn, marksBtn, introCard;
    private int aspectMode;
    private static final int[] RESIZE_MODES = {
            AspectRatioFrameLayout.RESIZE_MODE_FIT,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL
    };
    private static final String[] ASPECTS = {Lang.t("Whole picture"), Lang.t("Zoom"), Lang.t("Fill the screen")};
    private boolean zapLoading, inPip, enteringPip;
    private final java.util.Set<String> blockedGroups = new java.util.HashSet<>();
    private int generation;
    private Runnable altRetry;
    private ProgressBar programBar;
    private SeekBar seekBar;
    private TextView scrubHint;
    private boolean scrubbing;
    /** A picker dialog (own window) is open: keep the overlay until it closes. */
    private boolean dialogOpen;
    /** Screen that started playback; "guide"/"favorites" make BACK return there. */
    private String origin = "";
    /** Football from the sport guide: the real clock of the match. */
    private final com.npiptv.app.data.FootballFeed.Match match = new com.npiptv.app.data.FootballFeed.Match();
    private com.npiptv.app.data.MatchClock matchClock;
    private long matchAskedAt;
    private boolean measuring;
    private TextView delayBtn;
    /** Overlay button that opened the current picker; focus goes back to it. */
    private View dialogOpener;
    private final Runnable dialogClosed = new Runnable() {
        @Override public void run() {
            dialogOpen = false;
            if (overlayVisible) {
                restoreOverlayFocus();
                keepOverlay();
            }
        }
    };

    /** When the current picker was opened, so a stuck flag can never block forever. */
    private long dialogOpenedAt;

    /** Marks a picker as open; false if one is already open (no double dialogs). */
    private boolean beginDialog() {
        // A picker that failed to show must not lock the other pickers for good:
        // the flag only counts as "open" for a few seconds unless a close resets it.
        if (dialogOpen && System.currentTimeMillis() - dialogOpenedAt < 5000) return false;
        dialogOpen = true;
        dialogOpenedAt = System.currentTimeMillis();
        View f = getCurrentFocus();
        dialogOpener = f != null && overlay != null && isInOverlay(f) ? f : null;
        return true;
    }

    private boolean isInOverlay(View v) {
        for (View p = v; p != null; ) {
            if (p == overlay) return true;
            android.view.ViewParent vp = p.getParent();
            p = vp instanceof View ? (View) vp : null;
        }
        return false;
    }

    /** Keeps focus on a visible overlay control: the opener, else "Pausa". */
    private void restoreOverlayFocus() {
        if (overlay == null) return;
        View f = getCurrentFocus();
        if (f != null && isInOverlay(f) && f != overlay && f.isShown()) return;
        if (dialogOpener != null && dialogOpener.isShown() && dialogOpener.requestFocus()) return;
        focusRow();
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean overlayVisible = true;
    private boolean triedAlt;
    private java.util.List<String> hostQueue;
    private boolean hostSwitched;           // hostQueue has been used since it was built
    private volatile boolean ready;         // this start has shown a picture
    private String currentUrl = "";
    private int saveTicks;

    private String url, altUrl, key, type, id, seriesId, titleText, subText;
    private String logoUrl, channelId, channelName, epgId, categoryId;
    private boolean live;

    private Models.Channel epgChannel;
    private long programStart, programEnd;
    private String programNext = "";

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            sampleBitrate();
            // Not while the app is in the background: onPause pauses playback on
            // purpose, and forcing it back on would play audio behind the launcher.
            if (live && player != null && resumed) {
                forcePlayAfterAutoStart();
                liveGuard();
                catchUp();
            }
            askMatchClock();
            updateUi();
            updateNextCard();
            updateIntro();
            if (!live && player != null && player.isPlaying()) {
                saveTicks++;
                if (saveTicks >= 5) { saveTicks = 0; saveProgress(); }
            }
            syncPrefetch();
            refreshDiskAhead();
            h.postDelayed(this, 1000);
        }
    };

    /** Not null for a match from the sport guide: keeps the picture close to live. */
    private com.npiptv.app.data.CatchUp catchUp;

    private void catchUp() {
        if (catchUp == null || shift != null || player == null || !player.isPlaying()) return;
        float speed = catchUp.tick(player.getTotalBufferedDuration());
        if (player.getPlaybackParameters().speed != speed) player.setPlaybackSpeed(speed);
    }

    // Live auto-recovery state (all unused for VOD).
    private boolean autoWantsPlay;          // an automatic (re)start must end up playing
    private long autoStartAt;
    private long liveWatchdogAt;            // last time the picture was alive
    private long liveLastPos = -1;
    private long liveBufferingSince;
    private long livePlayStartedAt;         // start of the current uninterrupted playing stretch
    private long liveEndedRetryAt;
    private int liveRetries;                // reset after 20 s of continuous playback
    private boolean liveGaveUp;             // fail() was shown: do not retry until the user acts
    private boolean resumed;                // activity is in front (guards run only then)

    /**
     * After an automatic restart something (audio focus, a short onPause) can leave
     * playWhenReady=false, which looks like a frozen frame until the user presses Play.
     */
    private void forcePlayAfterAutoStart() {
        if (!autoWantsPlay || !resumed) return;
        if (player.isPlaying()) { autoWantsPlay = false; return; }
        // Suppressed = someone outside the app (audio focus) paused us; that is not
        // a broken stream, and overriding it would steal focus back.
        if (player.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return;
        if (!player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED
                && System.currentTimeMillis() - autoStartAt > 1500) {
            player.setPlayWhenReady(true);
            updateUi();
        }
    }

    /** Detects a dead live picture (ended, stuck buffering, silently stopped) and reconnects. */
    private void liveGuard() {
        if (dialogOpen || liveGaveUp) return; // a dialog may legitimately pause the player
        long now = System.currentTimeMillis();
        if (!player.getPlayWhenReady()) {
            // The user wants it paused: nothing to recover.
            liveWatchdogAt = now;
            liveBufferingSince = 0;
            livePlayStartedAt = 0;
            return;
        }
        if (player.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            // Paused by the system (audio focus, call): not a dead stream.
            liveWatchdogAt = now;
            liveBufferingSince = 0;
            livePlayStartedAt = 0;
            return;
        }
        long pos = player.getCurrentPosition();
        boolean moved = pos != liveLastPos;
        liveLastPos = pos;
        boolean playing = player.isPlaying();
        if (playing) {
            if (livePlayStartedAt == 0) livePlayStartedAt = now;
            // Only a stable stretch earns a fresh retry budget, so a flapping stream still ends in fail().
            if (now - livePlayStartedAt > 20000) {
                liveRetries = 0;
                triedAlt = false;
                if (hostSwitched) {
                    // Hours later this host may break too: every host is worth a try again.
                    hostQueue = hostUrls();
                    hostQueue.remove(currentUrl);
                    hostSwitched = false;
                }
            }
        } else {
            livePlayStartedAt = 0;
        }
        if (playing || moved) {
            liveWatchdogAt = now;
            liveBufferingSince = 0;
            if (playing) return;
        }
        int state = player.getPlaybackState();
        if (state == Player.STATE_ENDED) {
            // A live stream should never end; at most once per second.
            if (now - liveEndedRetryAt >= 1000) {
                liveEndedRetryAt = now;
                retryLive("ended");
            }
        } else if (state == Player.STATE_BUFFERING || player.isLoading()) {
            if (liveBufferingSince == 0) liveBufferingSince = now;
            else if (!moved && now - liveBufferingSince > (!ready && moreHosts() ? 12000 : 25000)) retryLive("buffering");
        } else {
            liveBufferingSince = 0;
            if (!moved && now - liveWatchdogAt > 8000) retryLive("stalled");
        }
    }

    /**
     * Reconnects a dead live stream: the same URL twice (once when other hosts are left),
     * then the next host, then give up.
     * Bounded because liveRetries only resets after 20 s of real playback, hostQueue is
     * finite, and fail() sets liveGaveUp which switches the watchdog off.
     */
    private void retryLive(String reason) {
        if (dialogOpen || player == null || !live) return;
        if (shift != null) { start(0); return; }   // the recording ran dry
        // An error/host-switch restart is already scheduled.
        if (altRetry != null) return;
        if (!online()) { waitForNetwork(0); return; }
        long now = System.currentTimeMillis();
        liveWatchdogAt = now;
        liveBufferingSince = 0;
        if (liveRetries < (moreHosts() ? 1 : 2)) {
            liveRetries++;
            toastShort(Lang.t("Reconnecting…"));
            restart(currentUrl, 0, 500);
        } else if (moreHosts()) {
            nextHost(0, 1500);
        } else {
            liveRetries = 0; // lets a manual attempt work
            giveUp();
        }
    }

    private boolean moreHosts() { return hostQueue != null && !hostQueue.isEmpty(); }

    /** The current address on every host, best first. */
    private java.util.List<String> hostUrls() {
        return App.get().store.hostUrls(hostKey(), url);
    }

    /** Channels by id (shared with the channel test); films by key, their ids may be the same numbers. */
    private String hostKey() { return live ? channelId : key; }

    private void restart(final String u, final long at, long delay) {
        final int myGen = generation;
        if (altRetry != null) h.removeCallbacks(altRetry);
        altRetry = new Runnable() {
            @Override public void run() { if (myGen == generation) start(u, at, true); }
        };
        h.postDelayed(altRetry, delay);
    }

    private void nextHost(long at, long delay) {
        triedAlt = false;
        hostSwitched = true;
        toastShort(Lang.t("Switching host…"));
        restart(hostQueue.remove(0), at, delay);
    }

    private void giveUp() {
        if (live) { liveGaveUp = true; }
        fail(Lang.t("Could not play"));
    }

    private boolean online() {
        try {
            android.net.NetworkInfo n = ((android.net.ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE)).getActiveNetworkInfo();
            return n != null && n.isConnected();
        } catch (Exception e) { return true; }
    }

    /** No network is nobody's fault: keep the host and continue at the same place when it is back. */
    private void waitForNetwork(final long at) {
        final int myGen = generation;
        error.setText(Lang.t("No internet connection.\n\nContinues when the network is back."));
        error.setVisibility(View.VISIBLE);
        if (altRetry != null) h.removeCallbacks(altRetry);
        altRetry = new Runnable() {
            @Override public void run() {
                if (myGen != generation) return;
                if (online()) start(currentUrl, at, true);
                else h.postDelayed(this, 2000);
            }
        };
        h.postDelayed(altRetry, 2000);
    }

    // While paused (VOD only): keep downloading forward from the paused position to disk.
    private Prefetch prefetch;
    private long prefetchStartPos;

    // Real disk buffer after the RAM buffer (from the cache index), refreshed off the UI thread:
    // SimpleCache is synchronized and a large removeResource elsewhere can hold it for a while.
    private volatile long diskAheadMs = -1;
    private volatile boolean diskStatBusy;

    private void refreshDiskAhead() {
        if (live || player == null || diskStatBusy) return;
        final String u = currentUrl != null && !currentUrl.isEmpty() ? currentUrl : url;
        final long dur = Math.max(0, player.getDuration());
        final long buf = Math.max(0, player.getBufferedPosition());
        diskStatBusy = true;
        Thread t = new Thread(() -> {
            try { diskAheadMs = MediaCache.diskAheadMs(u, dur, buf); }
            catch (Throwable ignored) { diskAheadMs = -1; }
            finally { diskStatBusy = false; }
        }, "np-diskstat");
        t.setDaemon(true);
        t.start();
    }

    /** Removes cached data for the urls on a background thread (can be GBs; never on the UI thread). */
    private void removeCachedAsync(String... urls) {
        final Context app = getApplicationContext();
        final java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        for (String u : urls) if (u != null && !u.isEmpty()) set.add(u);
        if (set.isEmpty()) return;
        Thread t = new Thread(() -> {
            for (String u : set) MediaCache.removeUrl(app, u);
        }, "np-cache-clean");
        t.setDaemon(true);
        t.start();
    }

    /** Finished episodes whose video is still on disk. */
    private final java.util.List<String> seen = new java.util.ArrayList<>();

    private void removeSeen() {
        seen.remove(url);          // the same episode again
        seen.remove(currentUrl);
        removeCachedAsync(seen.toArray(new String[0]));
        seen.clear();
    }

    private void cancelPrefetch() {
        if (prefetch != null) { prefetch.cancel(); prefetch = null; }
    }

    private void syncPrefetch() {
        try {
            // Only during a real pause: not while loading the first time, rebuffering or after the end.
            if (live || player == null || player.getPlayWhenReady()
                    || player.getPlaybackState() != Player.STATE_READY || player.isLoading()) {
                cancelPrefetch();
                return;
            }
            long pos = player.getCurrentPosition();
            if (prefetch != null) {
                // The user sought: restart from the new position on the next tick.
                if (Math.abs(pos - prefetchStartPos) > 15000) cancelPrefetch();
                return; // a finished one is kept so the status can show "klart"
            }
            if (url == null || url.isEmpty()) return;
            long bitrate = 0;
            Format vf = currentVideoFormat();
            if (vf != null && vf.bitrate > 0) {
                bitrate = vf.bitrate;
                Format af = player.getAudioFormat();
                if (af != null && af.bitrate > 0) bitrate += af.bitrate;
            }
            if (bitrate <= 0) bitrate = 8_000_000;
            long want = Math.max(App.get().store.bufferMs(), 120_000);
            prefetchStartPos = pos;
            // Use the URL the player is actually loading (host may have been swapped); it is the cache key.
            String u = currentUrl != null && !currentUrl.isEmpty() ? currentUrl : url;
            prefetch = Prefetch.start(this, u, pos, Math.max(pos, player.getBufferedPosition()),
                    want, bitrate, Math.max(0, player.getDuration()), null);
        } catch (Throwable ignored) {}
    }

    private final Runnable hideOverlay = new Runnable() {
        @Override public void run() {
            // Focus must not keep the overlay alive: with a remote the focus stays
            // on "Spela" (or a channel/host button) while the user is not touching
            // anything, and the old check re-armed the timer forever. The countdown
            // is restarted by every key press instead (see keepOverlayCallers).
            if (scrubbing || dialogOpen) { h.postDelayed(this, 5000); return; }
            showOverlay(false);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        goFullscreen();

        url = getIntent().getStringExtra("url");
        altUrl = getIntent().getStringExtra("altUrl");
        titleText = getIntent().getStringExtra("title");
        subText = getIntent().getStringExtra("subtitle");
        logoUrl = getIntent().getStringExtra("logo");
        live = getIntent().getBooleanExtra("live", false);
        key = getIntent().getStringExtra("key");
        type = getIntent().getStringExtra("type");
        id = getIntent().getStringExtra("id");
        seriesId = getIntent().getStringExtra("seriesId");
        channelId = getIntent().getStringExtra("channelId");
        channelName = getIntent().getStringExtra("channelName");
        epgId = getIntent().getStringExtra("epgId");
        categoryId = getIntent().getStringExtra("categoryId");
        origin = getIntent().getStringExtra("origin");
        if (origin == null) origin = "";
        match.start = getIntent().getLongExtra("matchStart", 0);
        match.title = getIntent().getStringExtra("matchTitle");
        String[] blocked = getIntent().getStringArrayExtra("blocked_groups");
        if (blocked != null) blockedGroups.addAll(java.util.Arrays.asList(blocked));
        if (channelId == null || channelId.isEmpty()) channelId = id;
        if (channelName == null || channelName.isEmpty()) channelName = titleText;
        long startAt = getIntent().getLongExtra("startAt", 0);

        if (!live && seriesId != null && !seriesId.isEmpty()) marks = App.get().store.marks(seriesId);
        current = this;
        build();
        start(startAt);
        findNext();
        findArchive();
        h.post(tick);
    }

    private void goFullscreen() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void build() {
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        setContentView(root);

        playerView = new PlayerView(this);
        playerView.setUseController(false);
        playerView.setKeepContentOnPlayerReset(true);
        Busy.showBuffering(playerView);
        aspectMode = Math.max(0, Math.min(2, App.get().store.aspectIndex()));
        playerView.setResizeMode(RESIZE_MODES[aspectMode]);
        playerView.setClickable(false);
        root.addView(playerView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Our own text layer: it can be moved in time and lifted above the controls.
        if (playerView.getSubtitleView() != null) playerView.getSubtitleView().setVisibility(View.GONE);
        subView = new androidx.media3.ui.SubtitleView(this);
        SubtitleLook.apply(subView);
        root.addView(subView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View touch = new View(this);
        touch.setClickable(true);
        touch.setFocusable(false);
        touch.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            long basePos, lastTarget;
            boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent e) {
                if (player == null) return false;
                long dur = player.getDuration();
                boolean seekable = dur > 0 && (!live || shift != null);
                float topLimit = topBar != null ? topBar.getHeight() + Ui.dp(PlayerActivity.this, 2)
                        : Ui.dp(PlayerActivity.this, 78);
                float bottomLimit = v.getHeight() - (bottomBar != null
                        ? bottomBar.getHeight() : Ui.dp(PlayerActivity.this, 190));
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (e.getY() < topLimit || e.getY() > bottomLimit) return false;
                        downX = e.getX();
                        downY = e.getY();
                        basePos = player.getCurrentPosition();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (player == null) return true;
                        float dx = e.getX() - downX;
                        float dy = e.getY() - downY;
                        if (!dragging && seekable && Math.abs(dx) > Ui.dp(PlayerActivity.this, 12)
                                && Math.abs(dx) > Math.abs(dy)) {
                            dragging = true;
                            scrubbing = true;
                            showOverlay(true);
                            h.removeCallbacks(hideOverlay);
                        }
                        if (dragging) {
                            long delta = (long) (dx / (float) getResources()
                                    .getDisplayMetrics().widthPixels * 300_000L);
                            lastTarget = Math.max(0, Math.min(dur, basePos + delta));
                            if (dur > 0) {
                                seekBar.setProgress((int) (lastTarget * 1000 / dur));
                                showScrub(lastTarget, dur);
                            }
                            return true;
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (player == null) {
                            scrubbing = false;
                            dragging = false;
                            return true;
                        }
                        if (dragging) {
                            if (dur > 0) player.seekTo(lastTarget);
                            scrubbing = false;
                            scrubHint.setVisibility(View.GONE);
                            keepOverlay();
                            dragging = false;
                        } else {
                            if (overlayVisible) showOverlay(false);
                            else showOverlay(true);
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        scrubbing = false;
                        dragging = false;
                        if (scrubHint != null) scrubHint.setVisibility(View.GONE);
                        return true;
                }
                return false;
            }
        });
        root.addView(touch, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        overlay = buildOverlay();
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Not in the overlay, which hides after 5 s and took the explanation with it.
        root.addView(error, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildNextCard());
        root.addView(buildIntroCard());
    }

    /* ---------------- next episode ---------------- */

    private List<Models.Season> seasons;
    private Models.Episode nextEp;
    private long seasonsAskedAt;
    /** BACK on the card: this episode ends without starting the next one. */
    private boolean nextDismissed;
    private LinearLayout nextCard;
    private TextView nextCardTitle, nextCardTime;

    private View buildNextCard() {
        nextCard = Ui.col(this);
        Ui.pad(nextCard, 12, 8, 12, 8);
        nextCard.setBackground(Ui.shape(Ui.alpha(Ui.BG_SOFT, 0xF0), 10, this, Ui.accent(this), 1));
        nextCardTime = Ui.text(this, "", 11, Ui.accent(this), true);
        nextCard.addView(nextCardTime);
        nextCardTitle = Ui.text(this, "", 13, Ui.TEXT, true);
        nextCardTitle.setSingleLine(true);
        nextCardTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nextCardTitle.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
        nextCard.addView(nextCardTitle);
        if (Ui.isTelevision(this)) {
            nextCard.addView(Ui.text(this, Lang.t("OK: play now  ·  Back: cancel"), 11, Ui.DIM, false));
        } else {
            LinearLayout tap = Ui.row(this, 0);
            tap.setGravity(Gravity.CENTER_VERTICAL);
            tap.addView(Ui.text(this, Lang.t("Tap: play now"), 11, Ui.DIM, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            tap.addView(touchButton("×", Lang.t("Close"), new Runnable() {
                @Override public void run() { nextDismissed = true; updateNextCard(); }
            }));
            nextCard.addView(tap);
        }
        nextCard.setVisibility(View.GONE);
        nextCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startNext(); }
        });
        nextCard.setFocusable(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Ui.dp(this, 230), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        lp.rightMargin = Ui.dp(this, 32);
        lp.bottomMargin = Ui.dp(this, 170);   // clear of the controls
        nextCard.setLayoutParams(lp);
        return nextCard;
    }

    /** Looks up the episode after the one playing; the season list is fetched once. */
    private void findNext() {
        nextDismissed = false;
        nextEp = seasons == null ? null : Models.nextEpisode(seasons, id);
        if (seasons != null || live || seriesId == null || seriesId.isEmpty()) return;
        final Source src = App.get().source;
        if (src == null) return;
        seasonsAskedAt = SystemClock.elapsedRealtime();
        App.get().bg(new App.Job<List<Models.Season>>() {
            @Override public List<Models.Season> run() throws Exception { return src.seasons(seriesId); }
        }, new App.Done<List<Models.Season>>() {
            @Override public void done(List<Models.Season> value, Exception e) {
                if (isFinishing() || value == null || value.isEmpty()) return;
                seasons = value;
                nextEp = Models.nextEpisode(seasons, id);
                updateUi();
            }
        });
    }

    private void updateNextCard() {
        long dur = player == null ? 0 : player.getDuration();
        long left = dur - (player == null ? 0 : player.getCurrentPosition());
        long end = marks.endMs(dur);
        boolean ending = !live && !inPip && !scrubbing && dur > 120_000 && left <= end;
        // The list could not be fetched at the start: try again before the episode is over.
        if (!live && seasons == null && dur > 0 && left < 120_000
                && SystemClock.elapsedRealtime() - seasonsAskedAt > 20_000) findNext();
        boolean atOnce = marks.credits > 0 && App.get().store.autoCredits();
        boolean show = ending && nextEp != null && !nextDismissed && (atOnce || App.get().store.autoplayNext());
        if (!show) cardSince = -1;
        else if (cardSince < 0) cardSince = dur - left;
        // Marked credits are not worth sitting through: the next episode starts after a short countdown.
        if (show && marks.credits > 0) {
            left = Math.min(left, cardSince + com.npiptv.app.data.Marks.COUNTDOWN_MS - (dur - left));
            if (left <= 0 || (atOnce && player.getPlayWhenReady())) { startNext(); return; }
        }
        if (show) {
            String name = com.npiptv.app.data.Titles.episode(nextEp.title);
            nextCardTitle.setText(name.isEmpty() ? Lang.t("Episode ") + nextEp.episode : name);
            nextCardTime.setText("S" + nextEp.season + " E" + nextEp.episode + Lang.t("  ·  Next episode in ") + Math.max(0, (left + 999) / 1000) + " s");
        }
        if (show == (nextCard.getVisibility() == View.VISIBLE)) return;
        nextCard.setVisibility(show ? View.VISIBLE : View.GONE);
        nextCard.setAlpha(0f);
        if (show) nextCard.animate().alpha(1f).setDuration(220).start();
    }

    /** Where the next episode card came up. */
    private long cardSince = -1;

    /* ---------------- skip the intro ---------------- */

    /** Empty for films and channels. */
    private com.npiptv.app.data.Marks marks = new com.npiptv.app.data.Marks();

    private View buildIntroCard() {
        introCard = Ui.text(this, Lang.t("Skip intro") + (Ui.isTelevision(this) ? "  ·  OK" : ""), 14, Ui.TEXT, true);
        Ui.pad(introCard, 16, 11, 16, 11);
        introCard.setBackground(Ui.shape(Ui.alpha(Ui.BG_SOFT, 0xF0), 10, this, Ui.accent(this), 1));
        introCard.setVisibility(View.GONE);
        introCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { skipIntro(); }
        });
        introCard.setFocusable(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        lp.rightMargin = Ui.dp(this, 32);
        lp.bottomMargin = Ui.dp(this, 48);
        introCard.setLayoutParams(lp);
        return introCard;
    }

    private boolean inIntro() {
        return !live && !inPip && player != null && player.getDuration() > 0 && marks.inIntro(player.getCurrentPosition());
    }

    private boolean introSkipped;

    /** The controls have their own button for it. */
    private void updateIntro() {
        // Once per episode: whoever goes back into the intro wants to see it.
        if (!introSkipped && !scrubbing && inIntro() && player.getPlayWhenReady() && App.get().store.autoIntro()) {
            introSkipped = true;
            player.seekTo(marks.to);
        }
        introCard.setVisibility(!overlayVisible && !scrubbing && inIntro() ? View.VISIBLE : View.GONE);
    }

    private void skipIntro() {
        if (!inIntro()) return;
        player.seekTo(marks.to);
        introCard.setVisibility(View.GONE);
        if (overlayVisible) showOverlay(false);
    }

    /** The place is the one playing when the box is opened, however long the choice takes. */
    private void showMarks() {
        if (player == null || player.getDuration() <= 0) return;
        final long pos = player.getCurrentPosition(), dur = player.getDuration();
        String[] labels = {
                Lang.t("The intro starts here") + (marks.to > 0 ? "  ·  " + Util.fmtDuration(marks.from) : ""),
                Lang.t("The intro ends here") + (marks.to > 0 ? "  ·  " + Util.fmtDuration(marks.to) : ""),
                Lang.t("The credits start here") + (marks.credits > 0 ? "  ·  −" + Util.fmtDuration(marks.credits) : ""),
                autoLabel(false, App.get().store.autoIntro()),
                autoLabel(true, App.get().store.autoCredits()),
                Lang.t("Remove the marks")};
        if (!beginDialog()) return;
        try {
            Dialogs.choose(this, Lang.t("Intro and credits") + "  ·  " + Util.fmtDuration(pos), labels, new Dialogs.Pick() {
                @Override public void pick(int index, String value) {
                    if (index == 3 || index == 4) {
                        com.npiptv.app.data.Store store = App.get().store;
                        boolean credits = index == 4, on = !(credits ? store.autoCredits() : store.autoIntro());
                        if (credits) store.setAutoCredits(on); else store.setAutoIntro(on);
                        toastLong(autoLabel(credits, on));
                        return;
                    }
                    boolean ok = true;
                    if (index == 0) ok = marks.introStarts(pos, dur);
                    else if (index == 1) ok = marks.introEnds(pos, dur);
                    else if (index == 2) ok = marks.creditsStart(pos, dur);
                    else marks = new com.npiptv.app.data.Marks();
                    if (ok) App.get().store.setMarks(seriesId, marks);
                    toastLong(ok ? Lang.t("Saved for the whole series.")
                            : Lang.t("That cannot be right here. Play to the right place first."));
                    updateUi();
                }
            }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
        keepOverlay();
    }

    private static String autoLabel(boolean credits, boolean on) {
        return (credits ? Lang.t("Start the next episode as soon as the credits start") : Lang.t("Skip the intro automatically"))
                + ": " + (on ? Lang.t("on") : Lang.t("off"));
    }

    static String episodeLabel(Models.Episode ep) {
        String name = com.npiptv.app.data.Titles.episode(ep.title);
        return "S" + ep.season + " E" + ep.episode + (name.isEmpty() ? "" : "  ·  " + name);
    }

    /* ---------------- seeking with the remote ---------------- */

    private long seekTarget = -1, lastSeekStepAt;
    private final Runnable commitSeek = new Runnable() {
        @Override public void run() {
            if (player != null && seekTarget >= 0) player.seekTo(seekTarget);
            cancelSeek();
            updateUi();
        }
    };

    private void cancelSeek() {
        h.removeCallbacks(commitSeek);
        seekTarget = -1;
        scrubbing = false;
    }

    /**
     * Presses add up and the film jumps once, half a second after the last one: a seek per
     * press reloads the stream every time. Held keys go faster the longer they are held.
     */
    private void seekStep(boolean forward, KeyEvent e) {
        long dur = player == null ? 0 : player.getDuration();
        if (live && shift == null) {
            if (!forward) beginShift(behindEdge() + 10_000, true);
            return;
        }
        if (dur <= 0) return;
        long held = e == null ? 0 : e.getEventTime() - e.getDownTime();
        boolean repeat = e != null && e.getRepeatCount() > 0;
        long now = SystemClock.elapsedRealtime();
        if (repeat && now - lastSeekStepAt < 120) return;
        lastSeekStepAt = now;
        long step = !repeat ? (forward ? 30_000 : 10_000)
                : Math.max(10_000, held > 4000 ? dur / 80 : held > 1500 ? dur / 200 : 0);
        long from = seekTarget >= 0 ? seekTarget : player.getCurrentPosition();
        seekTarget = Math.max(0, Math.min(dur - 1000, from + (forward ? step : -step)));
        scrubbing = true;
        showOverlay(true);
        seekBar.setProgress((int) (seekTarget * 1000 / dur));
        long diff = seekTarget - player.getCurrentPosition();
        scrubHint.setText(Util.fmtDuration(seekTarget) + "   (" + (diff < 0 ? "−" : "+")
                + Util.fmtDuration(Math.abs(diff)) + ")");
        scrubHint.setVisibility(View.VISIBLE);
        h.removeCallbacks(commitSeek);
        h.postDelayed(commitSeek, 500);
    }

    /* ---------------- sleep timer ---------------- */

    private static final int[] SLEEP_MINUTES = {0, 30, 60, 90, 120};
    private static final Handler SLEEP = new Handler(Looper.getMainLooper());
    /** Static: the timer goes on over channel changes and in the mini player. */
    private static long sleepAt;
    private static PlayerActivity current;
    private static final Runnable SLEEP_NOW = new Runnable() {
        @Override public void run() {
            sleepAt = 0;
            if (current != null) current.finish();
            MultiActivity.close();
            MiniPlayer.stop();
        }
    };

    private static int sleepMinutesLeft() {
        return sleepAt == 0 ? 0 : (int) Math.max(1, (sleepAt - SystemClock.uptimeMillis() + 59_999) / 60_000);
    }

    private static void setSleep(int minutes) {
        SLEEP.removeCallbacks(SLEEP_NOW);
        sleepAt = minutes == 0 ? 0 : SystemClock.uptimeMillis() + minutes * 60_000L;
        if (minutes > 0) SLEEP.postAtTime(SLEEP_NOW, sleepAt);
    }

    /** One press: the next longer time, after the longest it is off. */
    /* ---------------- the real match clock ---------------- */

    private long matchTime() { return matchClock == null ? -1 : matchClock.at(System.currentTimeMillis()); }

    /** At the start and then every other minute, until the match is over. */
    private void askMatchClock() {
        if (match.start <= 0 || !resumed || matchClock != null && matchClock.over()) return;
        if (matchAskedAt != 0 && SystemClock.elapsedRealtime() - matchAskedAt < 120_000) return;
        matchAskedAt = SystemClock.elapsedRealtime();
        final com.npiptv.app.data.MatchClock old = matchClock;
        App.get().bg(new App.Job<com.npiptv.app.data.MatchClock>() {
            @Override public com.npiptv.app.data.MatchClock run() throws Exception {
                return old == null ? com.npiptv.app.data.MatchClock.find(match) : old.refresh();
            }
        }, new App.Done<com.npiptv.app.data.MatchClock>() {
            @Override public void done(com.npiptv.app.data.MatchClock value, Exception e) {
                if (value != null && match.start > 0) matchClock = value;
            }
        });
    }

    /** The picture has its clock in a corner: hide everything and wait for OK. */
    private void startMeasuring() {
        setMore(false);
        h.removeCallbacks(hideOverlay);
        showOverlay(false);
        measuring = true;
        android.widget.Toast.makeText(this, Lang.t("Press OK exactly when the match clock in the picture changes to a new minute"),
                android.widget.Toast.LENGTH_LONG).show();
    }

    private void pickMinute() {
        long now = matchTime();
        if (now < 0) return;
        final List<Integer> delays = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (long m = now / 60_000; m >= 0 && labels.size() < 8; m--) {
            int seconds = (int) ((now - m * 60_000) / 1000);
            delays.add(seconds);
            labels.add(m + ":00  ·  " + com.npiptv.app.data.MatchClock.words(seconds) + Lang.t(" behind the match"));
        }
        if (!beginDialog()) return;
        try {
            Dialogs.choose(this, Lang.t("What did the clock in the picture show?"), labels.toArray(new String[0]), new Dialogs.Pick() {
                @Override public void pick(int index, String value) {
                    App.get().store.setMatchDelay(channelId, Math.max(1, delays.get(index)));
                    updateUi();
                    showOverlay(true);
                }
            }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (measuring && e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
            measuring = false;
            pickMinute();
            return true;
        }
        return super.dispatchTouchEvent(e);
    }

    private void showAspect() {
        String[] labels = ASPECTS.clone();
        labels[aspectMode] = "✓ " + labels[aspectMode];
        if (!beginDialog()) return;
        try {
            Dialogs.choose(this, Lang.t("Picture format"), labels, new Dialogs.Pick() {
                @Override public void pick(int index, String value) {
                    aspectMode = index;
                    App.get().store.setAspectIndex(index);
                    playerView.setResizeMode(RESIZE_MODES[index]);
                    updateUi();
                    showOverlay(true);
                }
            }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
        keepOverlay();
    }

    private void showSleep() {
        String[] labels = new String[SLEEP_MINUTES.length];
        labels[0] = sleepAt == 0 ? Lang.t("✓ Off") : Lang.t("Off  ·  closes in ") + sleepMinutesLeft() + " min";
        for (int i = 1; i < labels.length; i++) labels[i] = SLEEP_MINUTES[i] + Lang.t(" minutes");
        if (!beginDialog()) return;
        try {
            Dialogs.choose(this, Lang.t("Close the player after"), labels, new Dialogs.Pick() {
                @Override public void pick(int index, String value) {
                    setSleep(SLEEP_MINUTES[index]);
                    showOverlay(true);
                }
            }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
        keepOverlay();
    }

    private static android.graphics.drawable.Drawable fade(boolean top) {
        return new android.graphics.drawable.GradientDrawable(top
                ? android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM
                : android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xF2000000, 0xB8000000, 0x00000000});
    }

    /** For fingers only: the remote has its own keys for this. */
    private TextView touchButton(String sign, String name, final Runnable tap) {
        TextView t = Ui.text(this, sign, 24, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(name);
        t.setBackground(Ui.stateBg(this, 0x66000000, Ui.CARD_FOCUS, 99, 0, 0));
        t.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { tap.run(); }
        });
        t.setFocusable(false);
        return t;
    }

    private View buildOverlay() {
        FrameLayout o = new FrameLayout(this);

        LinearLayout top = Ui.row(this, 14);
        topBar = top;
        top.setBackground(fade(true));
        Ui.pad(top, 32, 20, 32, 36);

        if (!Ui.isTelevision(this)) {
            top.addView(touchButton("‹", Lang.t("Back"), new Runnable() {
                @Override public void run() { leave(); }
            }));
        }
        logoView = new LogoView(this, 76, 48, 8);
        top.addView(logoView, new LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 48)));
        logoView.setImage(logoUrl, titleText);

        LinearLayout info = Ui.col(this);
        top.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        LinearLayout titleRow = Ui.row(this, 10);
        title = Ui.text(this, titleText == null ? "" : titleText, 22, Ui.TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        liveBadge = Ui.text(this, live ? Lang.t("LIVE") : "", 11, 0xFF06121F, true);
        liveBadge.setBackground(Ui.shape(Ui.accent(this), 99, this, 0, 0));
        liveBadge.setPadding(Ui.dp(this, 9), Ui.dp(this, 3), Ui.dp(this, 9), Ui.dp(this, 3));
        liveBadge.setVisibility(live ? View.VISIBLE : View.GONE);
        titleRow.addView(liveBadge);

        healthDot = new View(this);
        LinearLayout.LayoutParams hdlp = new LinearLayout.LayoutParams(
                Ui.dp(this, 8), Ui.dp(this, 8));
        hdlp.leftMargin = Ui.dp(this, 8);
        healthDot.setLayoutParams(hdlp);
        healthDot.setBackground(Ui.shape(0xFF5E6B80, 99, this, 0, 0));
        titleRow.addView(healthDot);
        info.addView(titleRow);

        subtitle = Ui.text(this, subText == null ? "" : subText, 14, 0xFFC9D4E6, false);
        subtitle.setSingleLine(true);
        subtitle.setVisibility(live ? View.GONE : View.VISIBLE);
        info.addView(subtitle);

        programTitle = Ui.text(this, "", 15, Ui.accent(this), true);
        programTitle.setSingleLine(true);
        programTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        programTitle.setVisibility(View.GONE);
        info.addView(programTitle);

        programTimes = Ui.text(this, "", 12, 0xFFC9D4E6, false);
        programTimes.setSingleLine(true);
        programTimes.setEllipsize(android.text.TextUtils.TruncateAt.END);
        programTimes.setVisibility(View.GONE);
        info.addView(programTimes);

        programBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        programBar.setMax(1000);
        programBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.accent(this)));
        programBar.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        programBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 3));
        pbLp.topMargin = Ui.dp(this, 5);
        info.addView(programBar, pbLp);

        LinearLayout chips = Ui.col(this);
        LinearLayout chipRow = Ui.row(this, 6);
        LinearLayout formatRow = Ui.row(this, 6);   // HDR and surround sound: a row of their own, the title keeps its width
        for (int i = 0; i < stats.length; i++) {
            stats[i] = Ui.text(this, "", 11, Ui.TEXT, true);
            stats[i].setSingleLine(true);
            stats[i].setPadding(Ui.dp(this, 8), Ui.dp(this, 3), Ui.dp(this, 8), Ui.dp(this, 3));
            stats[i].setBackground(Ui.shape(0x22FFFFFF, 99, this, 0x33FFFFFF, 1));
            stats[i].setVisibility(View.GONE);
            (i < 6 ? chipRow : formatRow).addView(stats[i]);
        }
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.gravity = Ui.widthDp(this) >= 700 ? Gravity.END : Gravity.START;
        chips.addView(chipRow, rowLp);
        LinearLayout.LayoutParams formatLp = new LinearLayout.LayoutParams(rowLp);
        formatLp.gravity = rowLp.gravity;
        formatLp.topMargin = Ui.dp(this, 6);
        chips.addView(formatRow, formatLp);
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (Ui.widthDp(this) >= 700) {
            chipLp.gravity = Gravity.TOP;
            top.addView(chips, chipLp);
        } else {   // a phone held upright: under the title instead of squeezing it
            chipLp.topMargin = Ui.dp(this, 6);
            info.addView(chips, chipLp);
        }

        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.TOP;
        o.addView(top, tlp);

        LinearLayout bottom = Ui.col(this);
        bottomBar = bottom;
        bottom.setBackground(fade(false));
        Ui.pad(bottom, 32, 40, 32, 20);

        status = Ui.text(this, "", 14, Ui.TEXT, false);
        status.setPadding(0, Ui.dp(this, 2), 0, 0);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setVisibility(live ? View.GONE : View.VISIBLE);
        bottom.addView(status);

        scrubHint = Ui.text(this, "", 20, Ui.accent(this), true);
        scrubHint.setVisibility(View.GONE);
        bottom.addView(scrubHint);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setId(View.generateViewId());
        seekBar.setFocusable(!live);
        seekBar.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean focused) {
                seekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(
                        focused ? 0xFFFFFFFF : Ui.accent(PlayerActivity.this)));
                seekBar.setScaleY(focused ? 1.5f : 1f);
            }
        });
        seekBar.setOnKeyListener(new View.OnKeyListener() {
            @Override public boolean onKey(View v, int code, KeyEvent e) {
                boolean right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (e.getAction() == KeyEvent.ACTION_DOWN) focusRow();
                    keepOverlay();
                    return true;
                }
                if (!right && code != KeyEvent.KEYCODE_DPAD_LEFT) return false;
                if (e.getAction() == KeyEvent.ACTION_DOWN) seekStep(right, e);
                return true;
            }
        });
        seekBar.setPadding(Ui.dp(this, 10), Ui.dp(this, 1), Ui.dp(this, 10), Ui.dp(this, 1));   // room for the thumb at both ends
        seekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.accent(this)));
        seekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.accent(this)));
        seekBar.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0x55FFFFFF));
        seekBar.setVisibility(live ? View.GONE : View.VISIBLE);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser || player == null) return;
                long d = player.getDuration();
                if (d > 0) {
                    scrubbing = true;
                    showScrub(value * d / 1000, d);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {
                scrubbing = true;
                h.removeCallbacks(hideOverlay);
                showOverlay(true);
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                if (player != null) {
                    long d = player.getDuration();
                    if (d > 0) player.seekTo(bar.getProgress() * d / 1000);
                }
                scrubbing = false;
                scrubHint.setVisibility(View.GONE);
                keepOverlay();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 22));
        plp.topMargin = Ui.dp(this, 1);
        bottom.addView(seekBar, plp);

        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(this);
        scroll.setFocusable(false);   // no ring of its own: the remote would vanish here
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout controls = Ui.row(this, 6);
        scroll.addView(controls);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(0, Ui.dp(this, 6), 0, 0);
        boolean touchscreen = getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);

        playBtn = pill(Lang.t("Pause"), R.drawable.ic_pause, new Runnable() {
            @Override public void run() {
                togglePlay();
            }
        }, null);
        introBtn = pill(Lang.t("Skip intro"), R.drawable.ic_next, new Runnable() {
            @Override public void run() { skipIntro(); }
        }, null);
        introBtn.setVisibility(View.GONE);
        paint(introBtn);
        controls.addView(introBtn);
        controls.addView(playBtn);

        // The remote changes channel with UP/DOWN; a finger needs something to press.
        if (live && touchscreen) {
            controls.addView(pill(Lang.t("Previous channel"), R.drawable.ic_chevron_down, new Runnable() {
                @Override public void run() { zap(-1); }
            }, null));
            controls.addView(pill(Lang.t("Next channel"), R.drawable.ic_chevron_up, new Runnable() {
                @Override public void run() { zap(1); }
            }, null));
        }

        rewindBtn = pill(Lang.t("10 s back"), R.drawable.ic_rewind, new Runnable() {
            @Override public void run() { seekStep(false, null); }
        }, null);
        controls.addView(rewindBtn);
        forwardBtn = pill(Lang.t("30 s forward"), R.drawable.ic_forward, new Runnable() {
            @Override public void run() { seekStep(true, null); }
        }, null);
        controls.addView(forwardBtn);
        nextBtn = pill(Lang.t("Next episode"), R.drawable.ic_next, new Runnable() {
            @Override public void run() { startNext(); }
        }, null);
        nextBtn.setVisibility(View.GONE);
        controls.addView(nextBtn);
        liveEdgeBtn = pill(Lang.t("Go to live"), R.drawable.ic_live, new Runnable() {
            @Override public void run() {
                start(0);
            }
        }, null);
        controls.addView(liveEdgeBtn);

        restartBtn = pill(Lang.t("From the start"), R.drawable.ic_restart, new Runnable() {
            @Override public void run() { programFromStart(); }
        }, new Runnable() {
            @Override public void run() { if (archiveChannel != null) Archive.list(PlayerActivity.this, archiveChannel); }
        });
        liveRewindBtn = pill(Lang.t("10 s back"), R.drawable.ic_rewind, new Runnable() {
            @Override public void run() {
                setMore(false);
                seekStep(false, null);
            }
        }, null);

        // A button with choices shows them all, with the current one marked.
        audioBtn = pill(Lang.t("Audio"), R.drawable.ic_audio, new Runnable() {
            @Override public void run() { showTracks(C.TRACK_TYPE_AUDIO); }
        }, null);
        subBtn = pill(Lang.t("Subtitles"), R.drawable.ic_subtitles, new Runnable() {
            @Override public void run() { showTracks(C.TRACK_TYPE_TEXT); }
        }, null);
        controls.addView(subBtn);
        controls.addView(audioBtn);
        moreBtn = pill(Lang.t("More"), R.drawable.ic_menu, new Runnable() {
            @Override public void run() { setMore(!moreOpen); }
        }, null);
        controls.addView(moreBtn);
        aspectBtn = pill(ASPECTS[aspectMode], R.drawable.ic_aspect, new Runnable() {
            @Override public void run() { showAspect(); }
        }, null);
        recentBtn = pill(Lang.t("Last channel"), R.drawable.ic_recent, new Runnable() {
            @Override public void run() { lastChannel(); }
        }, new Runnable() {
            @Override public void run() { showRecent(); }
        });
        TextView multiBtn = pill(Lang.t("Several channels"), R.drawable.ic_multi, new Runnable() {
            @Override public void run() {
                if ("multi".equals(origin)) { leave(); return; }
                Players.Item it = currentItem();
                park(0);
                MultiActivity.open(PlayerActivity.this, it);
                finish();
            }
        }, null);
        sleepBtn = pill("Timer", R.drawable.ic_timer, new Runnable() {
            @Override public void run() { showSleep(); }
        }, null);
        marksBtn = pill(Lang.t("Intro and credits"), R.drawable.ic_series, new Runnable() {
            @Override public void run() { showMarks(); }
        }, null);
        extras.add(marksBtn);
        extras.add(liveRewindBtn);
        extras.add(restartBtn);
        extras.add(aspectBtn);
        extras.add(recentBtn);
        if (live) extras.add(multiBtn);
        delayBtn = pill(Lang.t("Measure delay"), R.drawable.ic_live, new Runnable() {
            @Override public void run() { startMeasuring(); }
        }, null);
        extras.add(delayBtn);
        extras.add(sleepBtn);
        if (hasHosts()) {
            hostBtn = pill("Host", R.drawable.ic_host, new Runnable() {
                @Override public void run() { showHostPicker(); }
            }, null);
            controls.addView(hostBtn, controls.indexOfChild(moreBtn));
            paint(hostBtn);
        }
        if (touchscreen) {
            extras.add(pill(Lang.t("Close"), R.drawable.ic_close, new Runnable() {
                @Override public void run() { leave(); }
            }, null));
        }
        for (TextView t : extras) {
            controls.addView(t);
            paint(t);
        }

        if (!live) for (int i = 0; i < controls.getChildCount(); i++) controls.getChildAt(i).setNextFocusUpId(seekBar.getId());
        layoutRow();

        bottom.addView(scroll);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        o.addView(bottom, blp);

        error = Ui.text(this, "", 22, Ui.DANGER, true);
        error.setGravity(Gravity.CENTER);
        error.setVisibility(View.GONE);
        return o;
    }

    /** The everyday buttons, or after "Mer" the others with their names. */
    private void setMore(boolean open) {
        if (moreOpen == open) return;
        moreOpen = open;
        setPill(moreBtn, open ? Lang.t("Less") : Lang.t("More"));
        layoutRow();
        focusRow();
    }

    private void focusRow() {
        View t = moreOpen ? moreBtn : introBtn.getVisibility() == View.VISIBLE ? introBtn : playBtn;
        if (t != null) t.requestFocus();
    }

    private void layoutRow() {
        boolean behind = live && shift != null;
        boolean hadIntro = introBtn.getVisibility() == View.VISIBLE;
        LinearLayout row = (LinearLayout) moreBtn.getParent();
        for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            boolean fits = v == moreBtn || extras.contains(v) == moreOpen;
            if (v == nextBtn) fits &= nextEp != null;
            else if (v == introBtn) {
                fits &= inIntro();
                if (!fits && v.hasFocus()) playBtn.requestFocus();
            }
            else if (v == marksBtn) fits &= !live && seriesId != null && !seriesId.isEmpty();
            else if (v == rewindBtn || v == forwardBtn) fits &= behind || !live;
            else if (v == liveEdgeBtn) fits &= behind;
            else if (v == liveRewindBtn) fits &= live && !behind;
            else if (v == restartBtn) fits &= live && archiveChannel != null;
            else if (v == recentBtn) fits &= live;
            else if (v == delayBtn) fits &= matchTime() >= 0;
            v.setVisibility(fits ? View.VISIBLE : View.GONE);
        }
        // A new episode is laid out before its length is known: the button comes up later, first in the row.
        if (!hadIntro && introBtn.getVisibility() == View.VISIBLE && overlayVisible && !dialogOpen && !seekBar.hasFocus()) {
            introBtn.requestFocus();
        }
    }

    /** The pill that shows its name: the marked one, or the last one touched. */
    private TextView openPill;

    /**
     * A round icon button that unfolds with its name when it is marked.
     * more = what holding OK does, null = nothing.
     */
    private TextView pill(String label, int iconRes, final Runnable action, final Runnable more) {
        final TextView t = Ui.text(this, "", 13, Ui.TEXT, true);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 42)));
        Ui.focusable(t);
        if (Build.VERSION.SDK_INT >= 26) t.setDefaultFocusHighlightEnabled(false);   // a square behind the round button
        t.setTag(label);
        t.setContentDescription(label);
        setIcon(t, iconRes);
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean on) { if (on) unfold(t); else if (openPill == t) unfold(null); }
        });
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                unfold(t);
                action.run();
                updateUi();
                keepOverlay();
            }
        });
        if (more != null) t.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { more.run(); keepOverlay(); return true; }
        });
        return t;
    }

    private void unfold(TextView t) {
        TextView was = openPill;
        openPill = t;
        if (was != null && was != t) paint(was);
        if (t != null) paint(t);
    }

    private void paint(TextView t) {
        boolean open = t == openPill;
        int ink = open ? 0xFF06121F : Ui.TEXT;
        boolean named = open || extras.contains(t) || t == subBtn || t == audioBtn || t == hostBtn || t == introBtn;   // language and host are always in sight
        String text = named ? (String) t.getTag() : "";
        if (!text.contentEquals(t.getText())) t.setText(text);
        t.setTextColor(ink);
        t.setBackground(Ui.shape(open ? Ui.accent(this) : 0x2EFFFFFF, 99, this, 0, 0));
        t.setCompoundDrawablePadding(named ? Ui.dp(this, 8) : 0);
        android.graphics.drawable.Drawable d = t.getCompoundDrawables()[0];
        if (d != null) d.setTint(ink);
    }

    private void setPill(TextView t, String label) {
        if (label.equals(t.getTag())) return;
        t.setTag(label);
        t.setContentDescription(label);
        paint(t);
    }

    private void setIcon(TextView t, int iconRes) {
        android.graphics.drawable.Drawable d = getResources().getDrawable(iconRes, getTheme()).mutate();
        int sz = Ui.dp(this, 18);
        d.setBounds(0, 0, sz, sz);
        t.setCompoundDrawables(d, null, null, null);
        paint(t);
    }

    private int playIcon;

    private void setPlayIcon(boolean playing) {
        int icon = playing ? R.drawable.ic_pause : R.drawable.ic_play;
        setPill(playBtn, playing ? Lang.t("Pause") : Lang.t("Play"));
        if (icon != playIcon) setIcon(playBtn, playIcon = icon);
    }

    private String hostName() {
        String now = Util.hostOf(currentUrl);
        List<String> hosts = App.get().store.fallbackHosts();
        for (int i = 0; i < hosts.size(); i++) if (sameHost(now, hosts.get(i))) return "Host " + (i + 2);
        return "Host 1";
    }

    private boolean hasHosts() {
        try { return !App.get().store.fallbackHosts().isEmpty(); }
        catch (Exception e) { return false; }
    }

    /**
     * Manual host switch for this channel only. Nothing else in the app is
     * touched: the same path is requested from another host.
     */
    private void showHostPicker() {
        final java.util.List<String> hosts = App.get().store.fallbackHosts();
        if (hosts.isEmpty()) {
            Dialogs.info(this, "Host",
                    Lang.t("You only have one host.\n\nAdd more in Settings → Account."));
            return;
        }
        final String original = url == null ? currentUrl : url;
        String originalBase = Util.hostOf(original);
        String now = Util.hostOf(currentUrl);
        final String[] labels = new String[hosts.size() + 1];
        labels[0] = (sameHost(now, originalBase) ? "✓ " : "") + "Host 1";
        for (int i = 0; i < hosts.size(); i++) {
            labels[i + 1] = (sameHost(now, hosts.get(i)) ? "✓ " : "") + "Host " + (i + 2)
                    + (sameHost(now, hosts.get(i)) ? ""
                    : App.get().store.hostBad(hosts.get(i)) ? Lang.t("  ·  did not answer just now") : "");
        }
        if (!beginDialog()) return;
        try {
        Dialogs.choose(this, Lang.t("Choose host"), labels, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                String target;
                if (index == 0) {
                    target = original;
                } else {
                    target = Util.swapHost(original, hosts.get(index - 1));
                }
                if (target == null || target.isEmpty()) return;
                hostQueue = hostUrls();
                hostQueue.remove(target);
                hostSwitched = false;
                triedAlt = false;
                toastShort("Host " + (index + 1));
                keepOverlay();
                start(target, live || player == null ? 0 : player.getCurrentPosition(), false);
            }
        }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
    }

    private static boolean sameHost(String a, String b) {
        if (a == null || b == null) return false;
        return a.equalsIgnoreCase(b);
    }

    private String toldMissing = "";

    /** What this device cannot decode, "" when picture and sound both work. */
    private static String unsupported(Tracks tracks) {
        String out = "";
        for (int type : new int[]{C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO}) {
            if (!tracks.containsType(type) || tracks.isTypeSupported(type)) continue;
            String codec = "";
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() == type && codec.isEmpty()) codec = codecName(g.getTrackFormat(0));
            }
            out += (out.isEmpty() ? "" : "\n") + (type == C.TRACK_TYPE_VIDEO ? Lang.t("The video format ") : Lang.t("The audio format "))
                    + codec + Lang.t(" is not supported by the device");
        }
        return out;
    }

    private static String codecName(Format f) {
        String mime = f.sampleMimeType == null ? "" : f.sampleMimeType;
        if (mime.contains("hevc")) return "HEVC";
        if (mime.contains("dolby-vision")) return "Dolby Vision";
        if (mime.contains("av01")) return "AV1";
        if (mime.contains("avc")) return "H.264";
        String audio = audioCodec(f);
        return audio.isEmpty() ? mime.substring(mime.indexOf('/') + 1) : audio;
    }

    private void toastLong(String text) {
        if (!resumed || inPip) return;
        try { android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show(); }
        catch (Exception ignored) {}
    }

    private void toastShort(String text) {
        if (!resumed || inPip) return;   // never on top of other apps
        try { android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show(); }
        catch (Exception ignored) {}
    }

    private void keepOverlay() {
        h.removeCallbacks(hideOverlay);
        h.postDelayed(hideOverlay, 5000);
    }

    /** Plays {@link #url} from the host most likely to work; the others wait in hostQueue. */
    /* ---------------- pause and rewind in live TV ---------------- */

    /** Not null = the player shows a recording of the channel, see TimeShift. */
    private com.npiptv.app.data.TimeShift shift;
    private boolean shiftPlays;
    /** The channel when the provider records it (catch-up), else null. */
    private Models.Channel archiveChannel;

    private void togglePlay() {
        if (player == null) return;
        // An intentional pause must never be overridden by the live guard.
        autoWantsPlay = false;
        liveGaveUp = false;
        int state = player.getPlaybackState();
        if (state == Player.STATE_IDLE && shift == null || state == Player.STATE_ENDED && !live && !reallyOver()) {
            // The stream broke: open it again at the same place.
            start(live ? 0 : Math.max(0, player.getCurrentPosition()));
            return;
        }
        if (state == Player.STATE_ENDED) {
            player.seekTo(0);
            player.setPlayWhenReady(true);
            return;
        }
        // getPlayWhenReady, not isPlaying, which is false while buffering: pausing must work then too.
        setPlaying(!player.getPlayWhenReady());
    }

    /** The film ended, it did not break off half way. */
    private boolean reallyOver() {
        return player.getDuration() - player.getCurrentPosition() < Store.OVER_MS;
    }

    private void setPlaying(boolean play) {
        if (live && shift != null) shiftPlays = play;
        if (live && !play && shift == null) { beginShift(behindEdge(), false); return; }
        player.setPlayWhenReady(play);
    }

    private long behindEdge() {
        long dur = player == null ? C.TIME_UNSET : player.getDuration();
        return dur == C.TIME_UNSET ? 0 : Math.max(0, dur - player.getCurrentPosition());
    }

    /** Swaps the stream for a recording of it, at the same place. */
    private void beginShift(final long behindMs, boolean play) {
        String at = currentUrl.contains(".m3u8") ? currentUrl
                : url != null && url.contains(".m3u8") ? Util.swapHost(url, Util.hostOf(currentUrl))
                : altUrl != null && altUrl.contains(".m3u8") ? Util.swapHost(altUrl, Util.hostOf(currentUrl)) : "";
        if (player == null || at == null || at.isEmpty()) {
            if (player != null) player.setPlayWhenReady(play);
            return;
        }
        shiftPlays = play;
        generation++;
        if (altRetry != null) { h.removeCallbacks(altRetry); altRetry = null; }
        player.setPlayWhenReady(false);
        player.stop();   // gives the connection to the recorder; the picture stays
        final int myGen = generation;
        shift = new com.npiptv.app.data.TimeShift(this, at, new com.npiptv.app.data.TimeShift.Listener() {
            @Override public void ready(long windowMs) {
                if (myGen == generation && resumed) start(currentUrl, Math.max(1, windowMs - behindMs), false);
            }
            @Override public void failed() {
                if (shift == null || !resumed) return;
                toastShort(Lang.t("The channel could not be buffered, back to live"));
                start(0);
            }
        });
        updateUi();
    }

    private void endShift() {
        if (shift != null) shift.stop();
        shift = null;
    }

    private void findArchive() {
        archiveChannel = null;
        final Source src = App.get().source;
        final String forId = channelId;
        if (!live || src == null) return;
        App.get().bg(new App.Job<Models.Channel>() {
            @Override public Models.Channel run() throws Exception { return src.channelById(forId); }
        }, new App.Done<Models.Channel>() {
            @Override public void done(Models.Channel ch, Exception e) {
                if (ch != null && ch.archive && forId != null && forId.equals(channelId)) archiveChannel = ch;
            }
        });
    }

    private void programFromStart() {
        if (archiveChannel == null) return;
        toastShort(Lang.t("Loading the programme…"));
        Archive.fromStart(this, archiveChannel, new Archive.Open() {
            @Override public void open(Players.Item it) {
                if (!resumed) return;
                it.full = true;
                Players.open(PlayerActivity.this, it);
                finish();
            }
        });
    }

    private void start(long startAt) {
        endShift();
        hostQueue = hostUrls();
        hostSwitched = false;
        ExoPlayer given = live ? MiniPlayer.take(url) : null;
        String first = given != null ? MiniPlayer.handedUrl : hostQueue.get(0);
        hostQueue.remove(first);
        start(first, startAt, false, given);
    }

    private void start(String u, long startAt, boolean automatic) { start(u, startAt, automatic, null); }

    /** @param given a player that already plays {@code u}, from the small window */
    private void start(String u, long startAt, boolean automatic, ExoPlayer given) {
        if (live) {
            // Automatic restarts must end up playing (see forcePlayAfterAutoStart);
            // a user-initiated start also re-arms the watchdog after a give-up.
            autoWantsPlay = automatic;
            autoStartAt = System.currentTimeMillis();
            liveWatchdogAt = autoStartAt;
            liveBufferingSince = 0;
            livePlayStartedAt = 0;
            liveLastPos = -1;
            if (!automatic) { liveGaveUp = false; liveRetries = 0; }
        }
        if (u == null || u.trim().isEmpty()) { fail(Lang.t("The channel has no address and cannot be played")); return; }
        currentUrl = u;
        ready = false;
        generation++;
        cancelSeek();
        if (altRetry != null) { h.removeCallbacks(altRetry); altRetry = null; }
        cancelPrefetch();
        boolean paused = automatic && !live && player != null && !player.getPlayWhenReady();
        release();
        try { bufferMaxMs = App.get().store.bufferMs(); } catch (Exception ignored) { bufferMaxMs = 30_000; }

        loadedBytes = 0;
        measuredBitrate = 0;
        lastStatsAt = 0;
        lastBytes = 0;
        final boolean more = moreHosts();
        // With another host to turn to, a dead address is not asked again and again first.
        DefaultLoadErrorHandlingPolicy errors = new DefaultLoadErrorHandlingPolicy(live ? -1 : 6) {
            @Override public long getRetryDelayMsFor(LoadErrorInfo info) {
                int code = httpCode(info.exception);
                if (more && !ready && (code == 404 || code == 410 || HostPlan.down(info.exception, code))) {
                    return C.TIME_UNSET;
                }
                return super.getRetryDelayMsFor(info);
            }
        };
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent("NPIPTV/1.0 (Android)")
                .setConnectTimeoutMs(more ? 6000 : 12000)
                .setReadTimeoutMs(more ? 10000 : 20000)
                .setAllowCrossProtocolRedirects(true);
        player = given != null ? given : new ExoPlayer.Builder(this, new Renderers(this, live))
                .setLoadControl(Players.buffer(live))
                // Live streams are endless: caching their segments would fill the
                // disk cache (and wear the flash) without ever being reusable.
                .setMediaSourceFactory(shift != null
                        ? new DefaultMediaSourceFactory(shift.source(this, http)) : live
                        ? new DefaultMediaSourceFactory(http).setLoadErrorHandlingPolicy(errors)
                        // VOD: the hand-over from the disk cache back to the network opens a new
                        // request right after Prefetch closed its own; Xtream panels often still
                        // count that connection for a few seconds and answer 403. Media3's
                        // default (3 tries, ~3 s) then fails over to another host and restarts
                        // the film. 6 tries back off 0+1+2+3+4+5 s = 15 s, well inside the RAM buffer.
                        : new DefaultMediaSourceFactory(MediaCache.wrap(this, http))
                                .setLoadErrorHandlingPolicy(errors))
                .build();
        player.addAnalyticsListener(loads = new AnalyticsListener() {
            @Override public void onLoadCompleted(androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime eventTime,
                                                 LoadEventInfo loadEventInfo, MediaLoadData mediaLoadData) {
                try { loadedBytes += loadEventInfo.bytesLoaded; } catch (Exception ignored) {}
            }
        });
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        String prefAudio = App.get().store.preferredAudio();
        player.setTrackSelectionParameters((tracks != null ? tracks : player.getTrackSelectionParameters()).buildUpon()
                .setPreferredAudioLanguage(prefAudio == null || prefAudio.isEmpty() ? null : prefAudio).build());
        playerView.setPlayer(player);
        final int myGen = generation;
        ready = given != null && given.getPlaybackState() == Player.STATE_READY;
        player.addListener(events = new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY && !ready) {
                    ready = true;
                    if (shift != null) return;
                    try { App.get().store.hostWorked(hostKey(), url, currentUrl); } catch (Exception ignored) {}
                }
                if (state == Player.STATE_BUFFERING && ready && catchUp != null && shift == null) {
                    catchUp.stalled();
                    if (player.getPlaybackParameters().speed != 1f) player.setPlaybackSpeed(1f);
                }
                if (state == Player.STATE_ENDED) {
                    if (nextEp != null && !nextDismissed && reallyOver() && App.get().store.autoplayNext()) {
                        startNext();
                    } else if (!live && reallyOver()) {
                        leave();
                        return;
                    } else {
                        showOverlay(true);
                    }
                }
                updateUi();
            }

            @Override public void onPlayerError(PlaybackException e) {
                if (myGen != generation) return;
                long at = live ? 0 : Math.max(0, player.getCurrentPosition());
                if (shift != null) { start(0); return; }
                if (!resumed) { park(at); return; }   // not on screen: sort it out on return
                if (!online()) { waitForNetwork(at); return; }
                String base = Util.hostOf(currentUrl);
                boolean down = HostPlan.down(e, httpCode(e));
                if (down) App.get().store.markHostBad(base);
                // The other format, on the host that is being played.
                String alt = altUrl == null ? "" : sameHost(base, Util.hostOf(url)) ? altUrl
                        : Util.swapHost(altUrl, base);
                if (!triedAlt && !alt.isEmpty() && !(down && moreHosts())) {
                    triedAlt = true;
                    restart(alt, at, 1500);
                } else if (moreHosts()) {
                    // A host that answered may still count the old connection for a moment.
                    nextHost(at, down ? 300 : 2000);
                } else if (live && liveRetries < 5) {
                    // One bad minute at the provider must not end the evening.
                    liveRetries++;
                    toastShort(Lang.t("Reconnecting…"));
                    restart(currentUrl, 0, 1500L * liveRetries);
                } else {
                    giveUp();
                }
            }

            @Override public void onTracksChanged(Tracks tracks) {
                String missing = unsupported(tracks);
                if (!missing.isEmpty() && !missing.equals(toldMissing)) toastLong(missing);
                toldMissing = missing;
                updateUi();
            }
            @Override public void onCues(final androidx.media3.common.text.CueGroup group) {
                if (extSubs != null) return;
                h.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (myGen == generation && extSubs == null) subView.setCues(group.cues);
                    }
                }, Math.max(0, subShift));
            }
            @Override public void onVideoSizeChanged(VideoSize v) {
                updateUi();
                rememberPicture(v);
            }
            @Override public void onIsPlayingChanged(boolean isPlaying) { updateUi(); }
        });

        catchUp = live && "guide".equals(origin) && App.get().store.lowDelay() ? new com.npiptv.app.data.CatchUp() : null;
        MediaItem item = new MediaItem.Builder()
                .setUri(shift != null ? com.npiptv.app.data.TimeShift.URI : u).build();
        if (given == null) player.setMediaItem(item);
        measuredFps = 0;
        measureFrames(myGen);
        if (given == null) player.prepare();
        if (startAt > 3000 || shift != null) player.seekTo(startAt);
        // A retry that fires in the background must not start sound behind the launcher.
        player.setPlayWhenReady(resumed && !paused && (shift == null || shiftPlays));
        error.setVisibility(View.GONE);
        showOverlay(true);
        keepOverlay();
        updateUi();
    }

    private String pictureOf = "";
    private int pictureHeight;

    /** The sport guide ranks by the real picture. An adaptive stream climbs: the best one counts. */
    private void rememberPicture(VideoSize v) {
        int height = Math.max(v.height, v.width * 9 / 16);
        if (!live || channelId == null || channelId.isEmpty() || v.height <= 0) return;
        if (channelId.equals(pictureOf) && height <= pictureHeight) return;
        pictureOf = channelId;
        pictureHeight = height;
        App.get().store.setSeenHeight(channelId, channelName, height);
    }

    /** The HTTP status behind a playback error, 0 when there is none. */
    static int httpCode(Throwable e) {
        for (int depth = 0; e != null && depth < 10; e = e.getCause(), depth++) {
            if (e instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                return ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) e).responseCode;
            }
        }
        return 0;
    }

    private void startNext() {
        Source src = App.get().source;
        if (nextEp == null || src == null) return;
        Models.Episode ep = nextEp;
        saveProgress();   // near the end this takes the finished episode off "Fortsätt titta"
        // Not at once: the new player is opening the same SimpleCache (both synchronise on it).
        seen.add(url);
        seen.add(currentUrl);
        h.postDelayed(new Runnable() { @Override public void run() { removeSeen(); } }, 30_000);
        cancelPrefetch();
        url = src.episodeUrl(ep);
        altUrl = "";
        id = ep.id;
        key = "series:" + ep.id;
        subText = episodeLabel(ep);
        subtitle.setText(subText);
        triedAlt = false;
        newTitle();
        useSubtitles(null, "");
        Models.Progress p = App.get().store.progress(key);
        start(p != null && App.get().store.resumeEnabled() ? p.position : 0);
        findNext();
        updateNextCard();
    }

    private void fail(String msg) {
        error.setText(msg + Lang.t("\n\nBack to choose something else."));
        error.setVisibility(View.VISIBLE);
        showOverlay(true);
    }

    private void updateUi() {
        if (player == null) return;
        if (!overlayVisible) return;
        int now = player.getPlaybackState();
        // What the button would change: also while the picture is still loading.
        setPlayIcon(altRetry != null || (shift != null && now == Player.STATE_IDLE ? shiftPlays
                : player.getPlayWhenReady() && now != Player.STATE_IDLE && now != Player.STATE_ENDED));
        updateStats();
        updateHealthDot();
        setPill(sleepBtn, sleepAt == 0 ? Lang.t("Timer: off") : "Timer: " + sleepMinutesLeft() + " min");
        setPill(aspectBtn, ASPECTS[aspectMode]);
        if (hostBtn != null) setPill(hostBtn, hostName());
        setPill(audioBtn, trackLabel(C.TRACK_TYPE_AUDIO));
        setPill(subBtn, trackLabel(C.TRACK_TYPE_TEXT));

        long pos = player.getCurrentPosition();
        long dur = player.getDuration();
        boolean seekable = dur > 0 && (!live || player.isCurrentMediaItemSeekable());
        seekBar.setVisibility(live && shift == null ? View.GONE : View.VISIBLE);
        seekBar.setFocusable(!live || shift != null);
        boolean behind = live && shift != null;
        layoutRow();
        liveBadge.setText(behind ? "TIMESHIFT" : Lang.t("LIVE"));
        status.setVisibility(live && !behind ? View.GONE : View.VISIBLE);
        if (!behind && liveEdgeBtn == openPill) playBtn.requestFocus();
        if (!scrubbing) {
            seekBar.setProgress(dur > 0 ? (int) (pos * 1000 / dur) : 0);
            scrubHint.setVisibility(View.GONE);
        }
        if (live) {
            if (behind) status.setText((player.getPlayWhenReady() ? Lang.t("Playing ") : Lang.t("Paused##behind "))
                    + Util.fmtDuration(dur > 0 ? Math.max(0, dur - pos) : 0) + Lang.t(" behind live"));
            updateProgram();
        } else if (dur > 0) {
            // ExoPlayer keeps loading while paused (setPlayWhenReady(false) does not stop the
            // loader) until maxBufferMs / targetBufferBytes is reached, so show the progress.
            String state = player.isPlaying() ? Lang.t("playing")
                    : player.getPlayWhenReady() && now != Player.STATE_ENDED ? Lang.t("loading…")
                    : (prefetch != null)
                        ? (prefetch.isDone() && prefetch.isFailed()
                            ? Lang.t("paused  ·  could not buffer to disk")
                        : prefetch.isRetrying()
                            ? Lang.t("paused  ·  the server does not answer, trying again…")
                        : prefetch.isDone()
                            ? Lang.t("paused  ·  saved ") + Util.fmtDuration(prefetch.wantMs())
                            : Lang.t("paused  ·  saving ") + Util.fmtDuration(prefetch.doneMs())
                                + " / " + Util.fmtDuration(prefetch.wantMs()))
                    : (!player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_READY
                        && player.isLoading())
                        ? Lang.t("paused  ·  buffering ") + Util.fmtDuration(Math.max(0, player.getTotalBufferedDuration()))
                            + " / " + Util.fmtDuration(bufferMaxMs)
                        : Lang.t("paused");
            status.setText(Util.fmtDuration(pos) + " / " + Util.fmtDuration(dur) + "  ·  " + state
                    + Lang.t("  ·  ends ") + Util.hm(System.currentTimeMillis() + Math.max(0, dur - pos)));
        } else {
            status.setText(Util.fmtDuration(pos) + "  ·  "
                    + (player.isPlaying() ? Lang.t("playing") : player.getPlayWhenReady() ? Lang.t("loading…") : Lang.t("paused")));
        }
    }

    private void showScrub(long target, long duration) {
        if (scrubHint == null) return;
        scrubHint.setText(Util.fmtDuration(target) + " / " + Util.fmtDuration(duration));
        scrubHint.setVisibility(View.VISIBLE);
    }

    private void sampleBitrate() {
        if (player == null) return;
        long nowMs = SystemClock.elapsedRealtime();
        if (lastStatsAt == 0) {
            lastStatsAt = nowMs;
            lastBytes = loadedBytes;
            return;
        }
        long dt = nowMs - lastStatsAt;
        long db = loadedBytes - lastBytes;
        if (dt >= 900) {
            if (db > 0) {
                long inst = db * 8000L / dt;
                measuredBitrate = measuredBitrate == 0 ? inst : (measuredBitrate * 3 + inst) / 4;
            }
            lastStatsAt = nowMs;
            lastBytes = loadedBytes;
        }
    }

    private void stat(int i, String text) {
        stats[i].setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        if (!text.contentEquals(stats[i].getText())) stats[i].setText(text);
    }

    /** Only what is known: FHD, 1920×1080, 50 fps, 4.2 Mbit/s, Buffert 12 s. */
    private void updateStats() {
        Format vf = currentVideoFormat();
        int w = vf != null ? vf.width : 0;
        int h = vf != null ? vf.height : 0;
        if (w <= 0 || h <= 0) {
            VideoSize vs = player.getVideoSize();
            w = vs.width;
            h = vs.height;
        }
        String quality = h > 0 ? resolutionLabel(w, h) : "";
        if (!quality.contentEquals(stats[0].getText())) {
            int color = "SD".equals(quality) ? Ui.DIM : "HD".equals(quality) ? Ui.OK : Ui.accent(this);
            stats[0].setBackground(Ui.shape(Ui.alpha(color, 0x55), 99, this, color, 1));
        }
        stat(0, quality);
        stat(1, w > 0 && h > 0 ? w + "×" + h : "");
        float fps = measuredFps > 0 ? measuredFps : vf != null ? vf.frameRate : 0;
        stat(2, fps > 0 ? Math.round(fps) + " fps" : "");
        long br = measuredBitrate > 0 ? measuredBitrate : vf != null ? vf.bitrate : 0;
        stat(3, br > 100_000 ? bitrateLabel(br) : "");
        long buffered = Math.max(0, player.getTotalBufferedDuration());
        stat(4, Lang.t("Buffer ") + (buffered < 60_000 ? buffered / 1000 + " s" : Util.fmtDuration(buffered))
                + (!live && diskAheadMs > 0 ? " + " + Util.fmtDuration(diskAheadMs) + Lang.t(" saved") : ""));
        long behind = live && shift == null ? player.getCurrentLiveOffset() : C.TIME_UNSET;   // only when the stream carries a clock
        String real = matchTime() < 0 ? "" : matchClock.text(System.currentTimeMillis());
        int measured = real.isEmpty() || shift != null ? 0 : App.get().store.matchDelay(channelId);
        if (!real.isEmpty()) stat(5, Lang.t("Match now: ") + real
                + (measured > 0 ? Lang.t("  ·  you are about ") + com.npiptv.app.data.MatchClock.words(measured) + Lang.t(" behind") : ""));
        else stat(5, behind > 0 && behind < 600_000 ? behind / 1000 + Lang.t(" s behind") : "");
        stat(6, vf == null ? "" : Util.hdrLabel(vf.sampleMimeType, vf.colorInfo == null ? -1 : vf.colorInfo.colorTransfer));
        Format af = player.getAudioFormat();
        stat(7, af == null ? "" : Util.audioLabel(af.sampleMimeType, af.channelCount));
    }

    private static String bitrateLabel(long br) {
        if (br <= 0) return "–";
        if (br >= 1_000_000) return String.format(Locale.ROOT, "%.1f Mbit/s", br / 1_000_000.0);
        return String.format(Locale.ROOT, "%d kbit/s", br / 1000);
    }
    private Format currentVideoFormat() {
        Format f = player.getVideoFormat();
        if (f != null) return f;
        Tracks tracks = player.getCurrentTracks();
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_VIDEO) continue;
            for (int i = 0; i < group.getMediaTrackGroup().length; i++) {
                if (group.isTrackSelected(i)) return group.getTrackFormat(i);
            }
        }
        return null;
    }
    private void updateHealthDot() {
        if (healthDot == null) return;
        if (!live) { healthDot.setVisibility(View.GONE); return; }
        healthDot.setVisibility(View.VISIBLE);
        HealthTest health = HealthTest.get(this);
        HealthTest.Result r = health.isLoaded() ? health.get(channelId) : null;
        int color = 0xFF5E6B80;
        if (r != null) {
            if ("ok".equals(r.state)) color = Ui.OK;
            else if ("slow".equals(r.state)) color = Ui.WARN;
            else if ("bad".equals(r.state) || "unclear".equals(r.state)) color = Ui.DANGER;
        }
        if (color == healthDotColor && healthDot.getBackground() != null) return;
        healthDotColor = color;
        healthDot.setBackground(Ui.shape(color, 99, this, 0, 0));
    }

    private int healthDotColor = 0;
    private static String resolutionLabel(int w, int h) {
        if (h >= 2000 || w >= 3800) return "4K";
        if (h >= 1400) return "QHD";
        if (h >= 1000) return "FHD";
        if (h >= 700) return "HD";
        if (h > 0) return "SD";
        return "–";
    }
    private static String languageName(String code) {
        if (code == null) return "";
        String c = code.trim().toLowerCase(Locale.ROOT);
        if (c.length() > 3) c = c.substring(0, 3);
        if (c.startsWith("sv") || c.equals("swe")) return Lang.t("Swedish");
        if (c.startsWith("en") || c.equals("eng")) return Lang.t("English");
        if (c.startsWith("de") || c.equals("ger") || c.equals("deu")) return Lang.t("German");
        if (c.startsWith("fr") || c.equals("fre") || c.equals("fra")) return Lang.t("French");
        if (c.startsWith("es") || c.equals("spa")) return Lang.t("Spanish");
        if (c.startsWith("it") || c.equals("ita")) return Lang.t("Italian");
        if (c.startsWith("no") || c.startsWith("nb") || c.equals("nor")) return Lang.t("Norwegian");
        if (c.startsWith("da") || c.equals("dan")) return Lang.t("Danish");
        if (c.startsWith("fi") || c.equals("fin")) return Lang.t("Finnish");
        if (c.startsWith("pl") || c.equals("pol")) return Lang.t("Polish");
        if (c.startsWith("ru") || c.equals("rus")) return Lang.t("Russian");
        if (c.startsWith("ar") || c.equals("ara")) return Lang.t("Arabic");
        if (c.startsWith("tr") || c.equals("tur")) return Lang.t("Turkish");
        if (c.startsWith("nl") || c.equals("dut") || c.equals("nld")) return Lang.t("Dutch");
        if (c.startsWith("pt") || c.equals("por")) return Lang.t("Portuguese");
        if (c.startsWith("cs") || c.equals("cze") || c.equals("ces")) return Lang.t("Czech");
        if (c.startsWith("el") || c.equals("gre") || c.equals("ell")) return Lang.t("Greek");
        if (c.startsWith("hu") || c.equals("hun")) return Lang.t("Hungarian");
        if (c.startsWith("uk") || c.equals("ukr")) return Lang.t("Ukrainian");
        if (c.startsWith("hi") || c.equals("hin")) return "Hindi";
        if (c.startsWith("th") || c.equals("tha")) return Lang.t("Thai");
        if (c.startsWith("ja") || c.equals("jpn")) return Lang.t("Japanese");
        if (c.startsWith("ko") || c.equals("kor")) return Lang.t("Korean");
        if (c.startsWith("zh") || c.equals("chi") || c.equals("zho")) return Lang.t("Chinese");
        if ("und".equals(c) || c.isEmpty()) return "";
        return c.toUpperCase(Locale.ROOT);
    }

    /* ---------------- EPG ---------------- */

    private void updateProgram() {
        if (!live) return;
        if (epgChannel == null) {
            epgChannel = new Models.Channel();
            epgChannel.id = channelId == null ? "" : channelId;
            epgChannel.name = channelName == null ? "" : channelName;
            epgChannel.epgId = epgId == null ? "" : epgId;
        }
        Epg epg = App.get().epg;
        if (!epg.isLoaded()) {
            epg.load(null);
            return;
        }
        long now = System.currentTimeMillis();
        if (programStart > 0 && now >= programStart && now < programEnd) {
            updateProgramBar(now);
            return;
        }
        Models.Program p = epg.now(epgChannel);
        if (p != null) {
            programStart = p.start;
            programEnd = p.end;
            programTitle.setText(p.title);
            programTitle.setVisibility(View.VISIBLE);
            programTimes.setVisibility(View.VISIBLE);
            programBar.setVisibility(View.VISIBLE);
            Models.Program nxt = epg.next(epgChannel);
            programNext = nxt == null ? "" : Lang.t("  ·  Next ") + Util.hm(nxt.start) + " " + nxt.title;
            updateProgramBar(now);
            if (subtitle.getText().toString().isEmpty()) subtitle.setText(Lang.t("Live broadcast"));
            subtitle.setVisibility(View.GONE);
        } else {
            Models.Program next = epg.next(epgChannel);
            programStart = 0;
            programEnd = 0;
            if (next != null) {
                programTitle.setText(Lang.t("Next: ") + next.title);
                programTitle.setVisibility(View.VISIBLE);
                programTimes.setText(Util.hm(next.start) + " – " + Util.hm(next.end));
                programTimes.setVisibility(View.VISIBLE);
                programBar.setVisibility(View.GONE);
            } else {
                programTitle.setVisibility(View.GONE);
                programTimes.setVisibility(View.GONE);
                programBar.setVisibility(View.GONE);
            }
        }
    }

    private void updateProgramBar(long now) {
        if (programEnd <= programStart) return;
        int pct = (int) Math.max(0, Math.min(1000,
                (now - programStart) * 1000L / (programEnd - programStart)));
        programBar.setProgress(pct);
        long left = Math.max(0, programEnd - now);
        long mins = (left + 59999) / 60000;
        String remaining = mins >= 60
                ? (mins / 60) + Lang.t(" h ") + (mins % 60) + Lang.t(" min left")
                : mins + Lang.t(" min left");
        String line = Util.hm(programStart) + " – " + Util.hm(programEnd)
                + "  ·  " + remaining + programNext;
        // The text only changes once a minute: do not relayout the overlay every second.
        if (!line.contentEquals(programTimes.getText())) programTimes.setText(line);
    }

    /* ---------------- audio / text tracks ---------------- */

    private static class TrackOption {
        Tracks.Group group;
        int index;
    }

    private List<TrackOption> trackOptions(int trackType) {
        List<TrackOption> options = new ArrayList<>();
        if (player == null) return options;
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != trackType) continue;
            for (int i = 0; i < group.getMediaTrackGroup().length; i++) {
                if (!group.isTrackSupported(i)) continue;
                TrackOption o = new TrackOption();
                o.group = group;
                o.index = i;
                options.add(o);
            }
        }
        return options;
    }

    private static int selectedTrack(List<TrackOption> options) {
        for (int i = 0; i < options.size(); i++) if (options.get(i).group.isTrackSelected(options.get(i).index)) return i;
        return -1;
    }

    private String trackLabel(int trackType) {
        List<TrackOption> options = trackOptions(trackType);
        int at = selectedTrack(options);
        String more = options.size() > 1 ? "  " + (at + 1) + "/" + options.size() : "";
        if (trackType == C.TRACK_TYPE_AUDIO) {
            if (at < 0) return Lang.t("Audio");
            Format f = options.get(at).group.getTrackFormat(options.get(at).index);
            return Lang.t("Audio: ") + trackLanguage(f) + more;
        }
        if (extSubs != null) return Lang.t("Subtitles: ") + extName;
        if (at < 0) return options.isEmpty() ? Lang.t("Subtitles: none") : Lang.t("Subtitles: off");
        return Lang.t("Subtitles: ") + trackLanguage(options.get(at).group.getTrackFormat(options.get(at).index)) + more;
    }

    /** All choices for the sound or the subtitles. */
    private void showTracks(final int trackType) {
        if (player == null) return;
        final boolean text = trackType == C.TRACK_TYPE_TEXT;
        final List<TrackOption> options = trackOptions(trackType);
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        int at = text && extSubs != null ? -1 : selectedTrack(options);
        for (int i = 0; i < options.size(); i++) {
            Format f = options.get(i).group.getTrackFormat(options.get(i).index);
            StringBuilder label = new StringBuilder(i == at ? "✓ " : "").append(trackLanguage(f));
            if (f.label != null && !f.label.isEmpty() && !f.label.equalsIgnoreCase(f.language)
                    && !f.label.equals(trackLanguage(f))) label.append("  ·  ").append(f.label);
            String codec = audioCodec(f);
            if (!text && !codec.isEmpty()) label.append("  ·  ").append(codec);
            if (!text && f.channelCount > 1) label.append("  ·  ").append(f.channelCount).append(Lang.t(" ch."));
            labels.add(label.toString());
            final int choice = i + 1;
            actions.add(new Runnable() {
                @Override public void run() {
                    if (text) useSubtitles(null, "");
                    applyTrack(trackType, choice, options);
                }
            });
        }
        if (text) {
            if (extSubs != null) { labels.add("✓ " + extName); actions.add(null); }
            labels.add((at < 0 && extSubs == null ? "✓ " : "") + Lang.t("No subtitles"));
            actions.add(new Runnable() {
                @Override public void run() {
                    useSubtitles(null, "");
                    applyTrack(trackType, options.size() + 1, options);
                }
            });
            if (!live) {
                labels.add(Lang.t("Download subtitles…"));
                actions.add(new Runnable() { @Override public void run() { findSubtitles(); } });
            }
            if (at >= 0 || extSubs != null) {
                labels.add(Lang.t("Adjust the timing…") + (subShift == 0 ? "" : "  ·  " + shiftLabel()));
                actions.add(new Runnable() { @Override public void run() { shiftSubtitles(); } });
            }
            for (int i = 0; i < SubtitleLook.PARTS.length; i++) {
                final int part = i;
                labels.add(SubtitleLook.NAMES[i] + "…  ·  " + SubtitleLook.value(i));
                actions.add(new Runnable() { @Override public void run() { subtitleLook(part); } });
            }
        } else if (options.isEmpty()) {
            Dialogs.info(this, Lang.t("Audio track"), Lang.t("No audio tracks found yet. Try again when the picture has started."));
            return;
        } else {
            labels.add(Lang.t("Automatic"));
            actions.add(new Runnable() { @Override public void run() { applyTrack(trackType, 0, options); } });
        }
        if (!beginDialog()) return;
        try {
            Dialogs.choose(this, text ? Lang.t("Subtitles") : Lang.t("Audio"), labels.toArray(new String[0]), new Dialogs.Pick() {
                @Override public void pick(int index, String value) {
                    showOverlay(true);
                    if (actions.get(index) != null) pickAction(actions.get(index));
                }
            }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
        keepOverlay();
    }

    /** After the dialog has closed, so that the choice may open the next one. */
    private void pickAction(final Runnable r) {
        h.post(new Runnable() { @Override public void run() { if (!isFinishing()) { r.run(); updateUi(); } } });
    }

    /* ---------------- subtitles ---------------- */

    private androidx.media3.ui.SubtitleView subView;
    /** A downloaded file shown instead of the tracks in the stream. */
    private com.npiptv.app.data.Subtitles extSubs;
    private String extName = "", extShown = "";
    /** Later (+) or earlier (-) than the file or stream says. */
    private long subShift;

    private final Runnable subTick = new Runnable() {
        @Override public void run() {
            if (extSubs == null) return;
            String now = player == null ? "" : extSubs.at(player.getCurrentPosition() - subShift);
            if (!now.equals(extShown)) {
                extShown = now;
                subView.setCues(now.isEmpty() ? java.util.Collections.<androidx.media3.common.text.Cue>emptyList()
                        : java.util.Collections.singletonList(
                                new androidx.media3.common.text.Cue.Builder().setText(now).build()));
            }
            h.postDelayed(this, 120);
        }
    };

    private void useSubtitles(com.npiptv.app.data.Subtitles file, String name) {
        h.removeCallbacks(subTick);
        extSubs = file;
        extName = name;
        extShown = "";
        subShift = 0;
        subView.setCues(java.util.Collections.<androidx.media3.common.text.Cue>emptyList());
        if (file != null) h.post(subTick);
    }

    private String shiftLabel() {
        return subShift == 0 ? Lang.t("in sync") : String.format(Lang.locale(), "%.1f s ", Math.abs(subShift) / 1000f)
                + (subShift > 0 ? Lang.t("later") : Lang.t("earlier"));
    }

    private void shiftSubtitles() {
        final long[] steps = {500, -500, 5000, -5000, 0};
        // Text inside the stream arrives just in time: it can be held back but not shown early.
        final boolean early = extSubs != null;
        String[] labels = {Lang.t("0.5 s later"), Lang.t("0.5 s earlier"), Lang.t("5 s later"), Lang.t("5 s earlier"), Lang.t("Reset")};
        if (!beginDialog()) return;
        try {
            Dialogs.choose(this, Lang.t("Subtitles: ") + shiftLabel(), labels, new Dialogs.Pick() {
                @Override public void pick(int index, String value) {
                    long shift = steps[index] == 0 ? 0 : subShift + steps[index];
                    if (shift < 0 && !early) {
                        shift = 0;
                        toastShort(Lang.t("These subtitles can only be shown later, not earlier"));
                    }
                    subShift = shift;
                    if (steps[index] != 0) pickAction(new Runnable() { @Override public void run() { shiftSubtitles(); } });
                }
            }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
    }

    private void subtitleLook(int part) {
        if (!beginDialog()) return;
        try {
            SubtitleLook.choose(this, part, new Runnable() {
                @Override public void run() { SubtitleLook.apply(subView); }
            }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
    }

    private void findSubtitles() {
        final String apiKey = App.get().store.subtitleKey();
        if (apiKey.isEmpty()) {
            Dialogs.promptOptional(this, "OpenSubtitles", Lang.t("API key from opensubtitles.com, free account"), "", false,
                    new Dialogs.TextOk() {
                @Override public void ok(String value) {
                    App.get().store.setSubtitleKey(value);
                    if (!App.get().store.subtitleKey().isEmpty()) findSubtitles();
                }
            });
            return;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("S(\\d+)\\s*E(\\d+)")
                .matcher((subText == null ? "" : subText) + " " + (titleText == null ? "" : titleText));
        final boolean episode = "series".equals(type) && m.find();
        final int season = episode ? Integer.parseInt(m.group(1)) : 0, number = episode ? Integer.parseInt(m.group(2)) : 0;
        final String name = com.npiptv.app.data.Subtitles.title(titleText);
        final int year = com.npiptv.app.data.VodFilter.released("", titleText) / 10000;
        final String forKey = key;
        toastShort(Lang.t("Searching subtitles…"));
        App.get().bg(new App.Job<List<com.npiptv.app.data.OpenSubs.Hit>>() {
            @Override public List<com.npiptv.app.data.OpenSubs.Hit> run() throws Exception {
                return com.npiptv.app.data.OpenSubs.search(apiKey, name, year, season, number);
            }
        }, new App.Done<List<com.npiptv.app.data.OpenSubs.Hit>>() {
            @Override public void done(final List<com.npiptv.app.data.OpenSubs.Hit> hits, Exception e) {
                if (!resumed || isFinishing() || !forKey.equals(key)) return;
                if (e != null || hits.isEmpty()) {
                    Dialogs.info(PlayerActivity.this, Lang.t("Subtitles##title"), e == null
                            ? Lang.t("Found no subtitles in your language or English for \"") + name + "\"." : subtitleError(e));
                    return;
                }
                String[] labels = new String[Math.min(20, hits.size())];
                for (int i = 0; i < labels.length; i++) {
                    labels[i] = languageName(hits.get(i).language) + "  ·  " + hits.get(i).release;
                }
                if (!beginDialog()) return;
                try {
                    Dialogs.choose(PlayerActivity.this, Lang.t("Subtitles for ") + name, labels, new Dialogs.Pick() {
                        @Override public void pick(int index, String value) { loadSubtitles(apiKey, hits.get(index), forKey); }
                    }, dialogClosed);
                } catch (RuntimeException ex) { dialogOpen = false; }
            }
        });
    }

    private void loadSubtitles(final String apiKey, final com.npiptv.app.data.OpenSubs.Hit hit, final String forKey) {
        App.get().bg(new App.Job<com.npiptv.app.data.Subtitles>() {
            @Override public com.npiptv.app.data.Subtitles run() throws Exception {
                return com.npiptv.app.data.OpenSubs.download(apiKey, hit);
            }
        }, new App.Done<com.npiptv.app.data.Subtitles>() {
            @Override public void done(com.npiptv.app.data.Subtitles file, Exception e) {
                if (!resumed || isFinishing() || !forKey.equals(key)) return;
                if (e != null) { Dialogs.info(PlayerActivity.this, Lang.t("Subtitles##title"), subtitleError(e)); return; }
                useSubtitles(file, languageName(hit.language));
                toastShort(Lang.t("The subtitles are shown"));
                updateUi();
            }
        });
    }

    private static String subtitleError(Exception e) {
        return e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException
                || e.getMessage() == null ? Lang.t("Could not reach OpenSubtitles.") : e.getMessage();
    }

    /* ---------------- refresh rate ---------------- */

    private volatile float measuredFps;

    private androidx.media3.exoplayer.video.VideoFrameMetadataListener frames;
    private Player.Listener events;
    private AnalyticsListener loads;

    /** Leaves the playing channel to the mini player instead of closing and opening it again. */
    private void giveToMini() {
        cancelPrefetch();
        playerView.setPlayer(null);
        player.removeListener(events);
        player.removeAnalyticsListener(loads);
        player.clearVideoFrameMetadataListener(frames);
        player.setPlaybackSpeed(1f);
        MiniPlayer.hand(player, url, currentUrl);
        player = null;
    }

    /** Counts the first frames of a stream; most live streams do not say what rate they have. */
    private void measureFrames(final int gen) {
        final long[] times = new long[61];
        player.setVideoFrameMetadataListener(frames = new androidx.media3.exoplayer.video.VideoFrameMetadataListener() {
            int n;
            @Override public void onVideoFrameAboutToBeRendered(long timeUs, long releaseNs, Format format,
                                                                android.media.MediaFormat mf) {
                if (n >= times.length) return;
                times[n++] = timeUs;
                if (n < times.length) return;
                final float fps = com.npiptv.app.data.FrameRate.measure(times);
                h.post(new Runnable() {
                    @Override public void run() {
                        if (gen != generation || fps == 0) return;
                        measuredFps = fps;
                        matchDisplay(fps);
                    }
                });
            }
        });
    }

    /** Only on TVs, and only between modes with the same resolution. The system resets it when the player closes. */
    private void matchDisplay(float fps) {
        if (android.os.Build.VERSION.SDK_INT < 23 || !App.get().store.matchFrameRate()
                || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return;
        android.view.Display display = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode now = display.getMode();
        List<android.view.Display.Mode> modes = new ArrayList<>();
        int current = -1;
        for (android.view.Display.Mode m : display.getSupportedModes()) {
            if (m.getPhysicalWidth() != now.getPhysicalWidth() || m.getPhysicalHeight() != now.getPhysicalHeight()) continue;
            if (m.getModeId() == now.getModeId()) current = modes.size();
            modes.add(m);
        }
        float[] rates = new float[modes.size()];
        for (int i = 0; i < rates.length; i++) rates[i] = modes.get(i).getRefreshRate();
        int pick = com.npiptv.app.data.FrameRate.pick(fps, rates, current);
        if (pick < 0) return;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredDisplayModeId = modes.get(pick).getModeId();
        getWindow().setAttributes(lp);
    }

    private void applyTrack(int trackType, int choice, List<TrackOption> options) {
        if (player == null) return;
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
        b.clearOverridesOfType(trackType);
        if (trackType == C.TRACK_TYPE_TEXT && choice == options.size() + 1) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
            player.setTrackSelectionParameters(b.build());
            return;
        }
        if (choice == 0) {
            b.setTrackTypeDisabled(trackType, false);
            if (trackType == C.TRACK_TYPE_AUDIO) b.setPreferredAudioLanguage(null);
            player.setTrackSelectionParameters(b.build());
            if (trackType == C.TRACK_TYPE_AUDIO) {
                try { App.get().store.setPreferredAudio(""); } catch (Exception ignored) {}
            }
            return;
        }
        int idx = choice - 1;
        if (idx < 0 || idx >= options.size()) return;
        TrackOption o = options.get(idx);
        b.setTrackTypeDisabled(trackType, false);
        b.setOverrideForType(new TrackSelectionOverride(o.group.getMediaTrackGroup(), o.index));
        if (trackType == C.TRACK_TYPE_TEXT) b.setPreferredTextLanguage(o.group.getTrackFormat(o.index).language);
        player.setTrackSelectionParameters(b.build());
        if (trackType == C.TRACK_TYPE_AUDIO) {
            try {
                Format f = o.group.getTrackFormat(o.index);
                String lang = f.language == null ? "" : f.language;
                App.get().store.setPreferredAudio(lang);
            } catch (Exception ignored) {}
        }
    }

    private static String trackLanguage(Format f) {
        String lang = languageName(f.language);
        if (!lang.isEmpty()) return lang;
        if (f.label != null && !f.label.isEmpty()) return f.label;
        return Lang.t("Track ") + (f.id == null ? "" : f.id);
    }

    private static String audioCodec(Format f) {
        return Util.audioCodec(f.sampleMimeType);
    }

    /* ---------------- channel zapping ---------------- */

    /**
     * Zapping asks the catalogue (SQLite) for the next/previous channel by id
     * instead of holding the whole channel list in memory (can be 100k+ rows).
     * Hidden channels, hidden categories and categories blocked by the caller
     * (parental control) are skipped; the search is bounded to ZAP_MAX_STEPS.
     */
    private static final int ZAP_MAX_STEPS = 30;

    private void zap(final int direction) {
        final Source s = App.get().source;
        if (s == null) return;
        if (zapLoading) { zapQueued += direction; return; }
        zapLoading = true;
        final String cat = categoryId == null ? "" : categoryId;
        final String from = channelId;
        final java.util.Set<String> hiddenChannels =
                new java.util.HashSet<>(App.get().store.hidden("live").keySet());
        final java.util.Set<String> skipGroups = new java.util.HashSet<>(blockedGroups);
        skipGroups.addAll(App.get().store.hidden("cat").keySet());
        // result: [0] = channel or null, [1] = "missing" | "same" | "none" | null
        final String[] why = new String[1];
        App.get().bg(new App.Job<Models.Channel>() {
            @Override public Models.Channel run() throws Exception {
                String cur = from;
                for (int step = 0; step < ZAP_MAX_STEPS; step++) {
                    Models.Channel n = s.liveNeighbor(cat, cur, direction);
                    if (n == null || n.id == null) {
                        why[0] = step == 0 ? "missing" : "none";
                        return null;
                    }
                    if (n.id.equals(from)) {
                        why[0] = step == 0 ? "same" : "none";
                        return null;
                    }
                    if (!hiddenChannels.contains(n.id) && !skipGroups.contains(n.group)) {
                        return n;
                    }
                    cur = n.id;
                }
                why[0] = "none";
                return null;
            }
        }, new App.Done<Models.Channel>() {
            @Override public void done(Models.Channel value, Exception e) {
                zapLoading = false;
                int more = Integer.signum(zapQueued);
                zapQueued -= more;
                if (isFinishing()) return;
                if (value == null) {
                    zapQueued = 0;
                    String w = why[0];
                    toastShort(e != null ? Lang.t("No channel list available")
                            : "missing".equals(w) ? Lang.t("The channel is not in this list")
                            : "same".equals(w) ? Lang.t("Only one channel in this list")
                            : Lang.t("No more channels in this list"));
                    showOverlay(true);
                    return;
                }
                switchTo(value);
                if (more != 0) zap(more);
            }
        });
    }

    /** Presses that came while the next channel was looked up. */
    private int zapQueued;
    private long switchedAt;
    private final Runnable startChannel = new Runnable() {
        @Override public void run() { start(0); }
    };

    /* ---------------- number keys: 1 2 5 = channel 125 ---------------- */

    private TypedNumber numbers;

    /** True when the key belonged to a channel number. */
    private boolean numberKey(int code) {
        if (numbers == null) numbers = new TypedNumber(root, new TypedNumber.Go() {
            @Override public void go(String number) { goToTyped(number); }
        });
        return numbers.key(code, live);
    }

    private void goToTyped(final String number) {
        final Source s = App.get().source;
        final String folder = categoryId == null ? "" : categoryId, from = channelId;
        if (s == null || !live || !resumed || dialogOpen) return;
        App.get().bg(new App.Job<Models.Channel>() {
            @Override public Models.Channel run() throws Exception { return Openers.byNumber(s, number, folder, blockedGroups); }
        }, new App.Done<Models.Channel>() {
            @Override public void done(Models.Channel ch, Exception e) {
                if (isFinishing() || !resumed || !live || from != channelId) return;   // another channel meanwhile
                if (ch == null) toastShort(Lang.t("Channel ") + number + Lang.t(" does not exist"));
                else if (!ch.id.equals(channelId)) jumpTo(ch);
            }
        });
    }

    /* ---------------- recently watched ---------------- */

    /** One press: back to the channel watched before this one. */
    private void lastChannel() {
        try {
            for (Models.Channel ch : App.get().store.recent()) {
                if (ch.id != null && !ch.id.equals(channelId)) { jumpTo(ch); return; }
            }
        } catch (Exception ignored) {}
        toastShort(Lang.t("You have not watched any other channel yet"));
    }

    private void showRecent() {
        final List<Models.Channel> recent;
        try { recent = App.get().store.recent(); } catch (Exception e) {
            Dialogs.info(this, Lang.t("Recent channels"), Lang.t("Could not read the history."));
            return;
        }
        if (recent.isEmpty()) {
            Dialogs.info(this, Lang.t("Recent channels"), Lang.t("You have not watched any channels yet."));
            return;
        }
        List<String> labels = new ArrayList<>();
        for (Models.Channel ch : recent) {
            String label = ch.name;
            if (ch.num != null && !ch.num.isEmpty()) label += Lang.t("  ·  Channel ") + ch.num;
            if (ch.id != null && ch.id.equals(channelId)) label = "✓ " + label;
            labels.add(label);
        }
        if (!beginDialog()) return;
        try {
        Dialogs.choose(this, Lang.t("Recent channels"), labels.toArray(new String[0]), new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index >= 0 && index < recent.size()) jumpTo(recent.get(index));
            }
        }, dialogClosed);
        } catch (RuntimeException ex) { dialogOpen = false; }
        keepOverlay();
    }

    /** A channel from another group: up and down go on in that group. */
    private void jumpTo(Models.Channel ch) {
        if (categoryId != null && !categoryId.isEmpty() && ch.group != null) categoryId = ch.group;
        switchTo(ch);
    }

    private void switchTo(Models.Channel ch) {
        Source s = App.get().source;
        if (s == null) return;
        url = s.liveUrl(ch);
        altUrl = s.liveUrlAlt(ch);
        if ("guide".equals(origin) && App.get().store.lowDelay() && altUrl.endsWith(".ts")) {
            String hls = url;   // as MatchActions.preferRaw
            url = altUrl;
            altUrl = hls;
        }
        titleText = ch.name;
        subText = Lang.t("Live broadcast");
        logoUrl = ch.logo;
        channelId = ch.id;
        channelName = ch.name;
        epgId = ch.epgId;
        live = true;
        key = "live:" + ch.id;
        type = "live";
        id = ch.id;
        match.start = 0;   // another channel, maybe another match
        matchClock = null;
        epgChannel = null;
        programStart = 0;
        programEnd = 0;
        programTitle.setVisibility(View.GONE);
        programTimes.setVisibility(View.GONE);
        programBar.setVisibility(View.GONE);
        title.setText(ch.name == null ? "" : ch.name);
        subtitle.setText(Lang.t("Live broadcast"));
        logoView.setImage(ch.logo, ch.name);
        liveBadge.setVisibility(View.VISIBLE);
        seekBar.setVisibility(View.GONE);
        triedAlt = false;
        newTitle();
        useSubtitles(null, "");
        findArchive();
        try {
            App.get().store.addRecent(ch);
            App.get().store.setLastChannel(ch.id);
        } catch (Exception ignored) {}
        // The first press opens at once. In a row of presses only the last channel is opened.
        long now = SystemClock.uptimeMillis();
        boolean row = now - switchedAt < 700;
        switchedAt = now;
        showOverlay(true);
        keepOverlay();
        if (row) h.postDelayed(startChannel, 350); else start(0);
    }

    private Players.Item currentItem() {
        Players.Item it = new Players.Item();
        it.url = url == null ? "" : url;
        it.altUrl = altUrl == null ? "" : altUrl;
        it.title = titleText == null ? "" : titleText;
        it.subtitle = subText == null ? "" : subText;
        it.logo = logoUrl == null ? "" : logoUrl;
        it.live = live;
        it.key = key == null ? "" : key;
        it.type = type == null ? "" : type;
        it.id = id == null ? "" : id;
        String u = it.url;
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        int dot = u.lastIndexOf('.');
        it.ext = dot > 0 && dot > u.lastIndexOf('/') ? u.substring(dot + 1) : "ts";
        it.epgId = epgId == null ? "" : epgId;
        it.categoryId = categoryId == null ? "" : categoryId;
        it.origin = origin == null ? "" : origin;
        it.matchTitle = match.title;
        it.matchStart = match.start;
        if (!live && player != null) it.startAt = player.getCurrentPosition();
        return it;
    }

    private void saveProgress() {
        if (player == null || live || key == null || key.isEmpty()) return;
        long pos = player.getCurrentPosition();
        long dur = player.getDuration();
        if (pos < 5000) return;
        Models.Progress p = new Models.Progress();
        p.key = key; p.type = type; p.id = id;
        p.seriesId = seriesId == null ? "" : seriesId;
        p.title = titleText; p.subtitle = subText;
        p.logo = logoUrl == null ? "" : logoUrl;
        p.position = pos; p.duration = dur;
        p.url = url;
        boolean episode = !p.seriesId.isEmpty();
        long end = episode ? marks.endMs(dur) : com.npiptv.app.data.Marks.filmEndMs(dur);
        try {
            Store store = App.get().store;
            store.saveProgress(p, end);
            if (!episode || nextEp == null || dur <= 0 || pos <= dur - end) return;
            // Seen to the end: the next episode is where the viewer is now, here and on the start page.
            Models.Progress n = store.progress("series:" + nextEp.id);
            if (n == null) {
                n = p;
                n.key = "series:" + nextEp.id;
                n.id = nextEp.id;
                n.subtitle = episodeLabel(nextEp);
                n.url = App.get().source.episodeUrl(nextEp);
                n.position = n.duration = 0;
            }
            store.saveProgress(n, 0);
        } catch (Exception ignored) {}
    }

    private void showOverlay(boolean show) {
        if (show && inPip) return;   // no room for buttons in the small window
        boolean wasVisible = overlayVisible;
        if (show && wasVisible) {
            // Already up: refresh only, no fade from zero and no focus jump to "Pausa".
            overlay.animate().cancel();
            overlay.setVisibility(View.VISIBLE);
            overlay.setAlpha(1f);
            updateUi();
            if (!dialogOpen) restoreOverlayFocus();
            keepOverlay();
            return;
        }
        overlayVisible = show;
        subView.setBottomPaddingFraction(show ? 0.3f : 0.08f);
        overlay.animate().cancel();
        if (show) {
            overlay.setVisibility(View.VISIBLE);
            overlay.setAlpha(0f);
            overlay.animate().alpha(1f).setDuration(180).start();
            overlay.setFocusable(true);
            setMore(false);
            updateUi();
            dialogOpener = null;
            focusRow();
            keepOverlay();
        } else {
            overlay.animate().alpha(0f).setDuration(180).withEndAction(new Runnable() {
                @Override public void run() {
                    if (!overlayVisible) overlay.setVisibility(View.INVISIBLE);
                }
            }).start();
            overlay.clearFocus();
        }
    }

    /** BACK is taken before the views: a focused button swallowed the first press. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && numberKey(code)) return true;
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER;
        if (measuring && e.getAction() == KeyEvent.ACTION_DOWN && (ok || code == KeyEvent.KEYCODE_BACK)) {
            measuring = false;
            if (ok) pickMinute();
            return true;
        }
        // The card owns OK only while the controls are hidden: there OK belongs to the marked button.
        if (nextCard.getVisibility() == View.VISIBLE && e.getAction() == KeyEvent.ACTION_DOWN
                && e.getRepeatCount() == 0 && (code == KeyEvent.KEYCODE_BACK || ok && !overlayVisible)) {
            if (ok) startNext();
            else { nextDismissed = true; updateNextCard(); }
            return true;
        }
        if (ok && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
                && introCard.getVisibility() == View.VISIBLE && !overlayVisible) {
            skipIntro();
            return true;
        }
        if (e.getKeyCode() != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && !isFinishing()) {
            if (overlayVisible && moreOpen) { setMore(false); keepOverlay(); }   // one step at a time
            else leave();
        }
        return true;
    }

    private void leave() {
        boolean backToList = live && !"multi".equals(origin) && !inPip && !enteringPip;
        if (backToList) MiniPlayer.setPending(currentItem());
        saveProgress();
        if (backToList && shift == null && player != null && ready && altRetry == null
                && MiniPlayer.usable(player)) giveToMini();
        // Before the mini player opens the same stream: many accounts allow only one.
        endShift();
        release();
        // Explicit allow-list: only Live-TV, Home (or unknown origin) land in
        // Live-TV on this channel; guide/favorites/search/health stay put.
        boolean toLive = backToList && ("".equals(origin) || "live".equals(origin)
                || "home".equals(origin));
        if (toLive) {
            // Return to the Live-TV list with this channel marked instead of
            // whatever screen the player was started from.
            android.content.Intent back = new android.content.Intent(this, MainActivity.class);
            back.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | android.content.Intent.FLAG_ACTIVITY_NO_USER_ACTION);
            back.putExtra(MainActivity.EXTRA_OPEN, "live");
            back.putExtra(MainActivity.EXTRA_CATEGORY, categoryId == null ? "" : categoryId);
            back.putExtra(MainActivity.EXTRA_CHANNEL, channelId == null ? "" : channelId);
            try { startActivity(back); } catch (Exception ignored) {}
        }
        finish();
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        // Any remote press restarts the 5 s auto-hide countdown while the overlay
        // is up, so it closes ~5 s after the last interaction wherever focus is.
        if (overlayVisible) keepOverlay();
        if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_INFO) {
            showOverlay(!overlayVisible);
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            showOverlay(!overlayVisible);
            return true;
        }
        if (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN) {
            if (live) zap(code == KeyEvent.KEYCODE_CHANNEL_UP ? 1 : -1);
            return true;
        }
        if (live && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
            // UP/DOWN zap like a set-top box; the buttons are one row, LEFT/RIGHT.
            zap(code == KeyEvent.KEYCODE_DPAD_UP ? 1 : -1);
            showOverlay(true);
            keepOverlay();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY
                || code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            boolean want = code == KeyEvent.KEYCODE_MEDIA_PLAY;
            // Separate play and pause keys do what they say; the combined one toggles.
            if (player != null && (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || want != player.getPlayWhenReady())) {
                togglePlay();
            }
            showOverlay(true);
            return true;
        }
        boolean forward = code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        boolean arrow = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        if ((!live || shift != null || !arrow) && (arrow && !overlayVisible || code == KeyEvent.KEYCODE_MEDIA_REWIND
                || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)) {
            seekStep(forward, e);
            // Stay on the timeline, so that the next LEFT/RIGHT seeks too.
            seekBar.requestFocus();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            boolean next = code == KeyEvent.KEYCODE_MEDIA_NEXT;
            if (live) zap(next ? 1 : -1);
            else if (next) startNext();
            else if (player != null) player.seekTo(0);
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_STOP) { leave(); return true; }
        return super.onKeyDown(code, e);
    }

    @Override public void onUserLeaveHint() {
        super.onUserLeaveHint();
        // A TV has no usable PiP window: leaving the app must simply pause.
        if (!Ui.allowPip(this) || player == null || !player.getPlayWhenReady()) return;
        if (Build.VERSION.SDK_INT >= 26
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            boolean ok = false;
            try {
                ok = enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
            } catch (Exception ignored) {}
            enteringPip = ok;
        }
    }

    @SuppressWarnings("deprecation")
    @Override public void onPictureInPictureModeChanged(boolean isInPipMode) {
        super.onPictureInPictureModeChanged(isInPipMode);
        handlePip(isInPipMode);
    }

    @Override public void onPictureInPictureModeChanged(boolean isInPipMode, Configuration config) {
        super.onPictureInPictureModeChanged(isInPipMode, config);
        handlePip(isInPipMode);
    }

    private void handlePip(boolean isInPip) {
        enteringPip = false;
        if (inPip == isInPip) return;
        inPip = isInPip;
        if (isInPip) {
            overlayVisible = false;
            if (overlay != null) overlay.setVisibility(View.GONE);
            updateNextCard();
            if (player != null) player.setPlayWhenReady(true);
        } else {
            showOverlay(true);
        }
    }

    /** The viewer's choice of sound and text: follows along when the stream is opened again. */
    private TrackSelectionParameters tracks;

    /** Another title: "Ingen text" and the languages stay, the exact tracks do not exist there. */
    private void newTitle() {
        introSkipped = false;
        release();
        // A reconnect waiting for the old channel would play it under the new one's name.
        if (altRetry != null) { h.removeCallbacks(altRetry); altRetry = null; }
        if (tracks != null) tracks = tracks.buildUpon().clearOverrides().build();
    }

    private void release() {
        cancelPrefetch();
        h.removeCallbacks(startChannel);
        if (player != null) {
            tracks = player.getTrackSelectionParameters();
            if (playerView != null) playerView.setPlayer(null);
            try { player.stop(); } catch (Exception ignored) {}
            player.release();
            player = null;
        }
    }

    @Override protected void onResume() {
        super.onResume();
        App.playerOpen = true;
        enteringPip = false;
        resumed = true;
        // Coming back from the background: the watchdog timestamps are stale.
        liveWatchdogAt = System.currentTimeMillis();
        liveLastPos = -1;
        liveBufferingSince = 0;
        goFullscreen();
        h.removeCallbacks(tick);
        h.post(tick);
        h.removeCallbacks(subTick);
        if (extSubs != null) h.post(subTick);
        if (parkedAt >= 0) {
            long at = parkedAt;
            parkedAt = -1;
            start(at);
        }
        // A film the user paused stays paused; live always continues at the live edge.
        if (player != null) player.setPlayWhenReady(live || !pausedByUser);
        pausedByUser = false;
    }

    /** Where to start again when the app comes back, -1 = the stream was never closed. */
    private long parkedAt = -1;

    /**
     * The app is not visible any more (HOME, screen saver, PiP window closed): close the stream.
     * A player that is only paused keeps loading, so it would fail, reconnect and change
     * host behind other apps, and hold on to the account's only connection.
     */
    @Override protected void onStop() {
        super.onStop();
        pictureOf = "";   // the channel may send something else tomorrow: measure again
        // A closed PiP window gets here without the clean-up in onPause.
        resumed = false;
        if (current == this) App.playerOpen = false;   // the next player may already be open
        h.removeCallbacks(tick);
        h.removeCallbacks(subTick);
        if (!isFinishing()) park(player == null || live ? 0 : player.getCurrentPosition());
    }

    private void park(long at) {
        if (parkedAt < 0) parkedAt = at;
        endShift();
        generation++;   // whatever is scheduled belongs to the closed stream
        if (altRetry != null) { h.removeCallbacks(altRetry); altRetry = null; }
        release();
    }

    /** The film was already paused when the app left the screen. */
    private boolean pausedByUser;

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        saveProgress();
        cancelPrefetch();
        if (inPip || enteringPip) {
            // PiP keeps playing: keep the live watchdog running there too.
            resumed = true;
            App.playerOpen = true;
            if (player != null) player.setPlayWhenReady(true);
            return;
        }
        if (current == this) App.playerOpen = false;
        if (isFinishing()) release();
        // Otherwise the ticker restarts the disk buffering that was just cancelled.
        h.removeCallbacks(tick);
        if (player != null) {
            pausedByUser = !player.getPlayWhenReady();
            player.setPlayWhenReady(false);
        }
    }

    @Override protected void onDestroy() {
        if (current == this) { App.playerOpen = false; current = null; }
        h.removeCallbacksAndMessages(null);
        saveProgress();
        cancelPrefetch();
        endShift();
        release();
        // The user wants what was buffered for a title to disappear when leaving it
        // (the player is released, so nothing reads the cache); LRU handles the rest.
        if (!live) { removeSeen(); removeCachedAsync(url, currentUrl, altUrl); }
        if (playerView != null) playerView.setPlayer(null);
        super.onDestroy();
    }
}
