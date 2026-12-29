package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.npiptv.app.App;
import com.npiptv.app.data.Models;

public class MainActivity extends Activity {
    /** Intent extras: open a section (only "live" so far) and mark a channel. */
    public static final String EXTRA_OPEN = "open";
    public static final String EXTRA_CATEGORY = "openCategory";
    public static final String EXTRA_CHANNEL = "openChannel";

    private FrameLayout root;
    private ShellView shell;

    /** A second BACK on Home within this window closes the app. */
    private static final long BACK_WINDOW_MS = 2500;
    private long backPressedAt;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // On a phone the navigation stays: when it is hidden, the first swipe back only brings it up.
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | (Ui.isTelevision(this) ? View.SYSTEM_UI_FLAG_HIDE_NAVIGATION : 0)
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        setContentView(root);
        route();
        if (App.get().store.language().isEmpty()) chooseLanguage();
        handleOpenExtras(getIntent());
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null || !"live".equals(intent.getStringExtra(EXTRA_OPEN))) return;
        if (shell == null) route();
        handleOpenExtras(intent);
    }

    /** Runs a pending "open Live-TV at this channel" request once. */
    private void handleOpenExtras(android.content.Intent intent) {
        if (intent == null || !"live".equals(intent.getStringExtra(EXTRA_OPEN))) return;
        String cat = intent.getStringExtra(EXTRA_CATEGORY);
        String ch = intent.getStringExtra(EXTRA_CHANNEL);
        // Remove first so a rotation/recreate does not jump again.
        intent.removeExtra(EXTRA_OPEN);
        intent.removeExtra(EXTRA_CATEGORY);
        intent.removeExtra(EXTRA_CHANNEL);
        if (shell != null) shell.openLive(cat, ch);
    }

    /** A TV remote needs a focused view before it can move anywhere. */
    private TypedNumber numbers;
    /** Key whose press was used here: its release must not reach the list. */
    private int usedKey = -1;

    /** The number keys in the lists, only with own channel numbers on. */
    private boolean numberKey(android.view.KeyEvent e) {
        int code = e.getKeyCode();
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) {
            boolean used = code == usedKey;
            if (used) usedKey = -1;
            return used;
        }
        if (shell == null || getWindow().getCurrentFocus() instanceof android.widget.EditText) return false;
        if (e.getRepeatCount() > 0) return code == usedKey;
        if (numbers == null) numbers = new TypedNumber(root, new TypedNumber.Go() {
            @Override public void go(String number) { playNumber(number); }
        });
        if (!numbers.key(code, TypedNumber.digit(code) >= 0 && App.get().store.ownNumbersOn())) return false;
        usedKey = code;
        return true;
    }

    private void playNumber(final String number) {
        final com.npiptv.app.data.Source s = App.get().source;
        if (s == null || !App.foreground) return;
        App.get().bg(new App.Job<Models.Channel>() {
            @Override public Models.Channel run() throws Exception {
                java.util.Set<String> adult = new java.util.HashSet<>();
                if (App.get().store.parentalEnabled()) {
                    for (Models.Category cat : s.liveCategories()) if (com.npiptv.app.data.Util.isAdult(cat.name)) adult.add(cat.id);
                }
                return Openers.byNumber(s, number, "", adult);
            }
        }, new App.Done<Models.Channel>() {
            @Override public void done(Models.Channel ch, Exception e) {
                if (isFinishing() || !App.foreground || s != App.get().source) return;
                if (ch != null) Openers.playChannel(MainActivity.this, ch);
                else android.widget.Toast.makeText(MainActivity.this, Lang.t("Channel ") + number + Lang.t(" does not exist"),
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (MoveMode.onKey(e) || numberKey(e)) return true;
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && isDpad(e.getKeyCode())) {
            View focused = getWindow().getCurrentFocus();
            if (focused == null) {
                if (shell != null && shell.focusContent()) return true;
                if (root != null && Ui.focusFirst(root)) return true;
            }
        }
        if (ListPager.onKey(getWindow().getCurrentFocus(), e)) return true;
        final View from = getWindow().getCurrentFocus();
        boolean used = super.dispatchKeyEvent(e);
        if (e.getAction() == android.view.KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
                && e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                && from == getWindow().getCurrentFocus() && atRightEdge(from) && MiniPlayer.enter(from)) return true;
        return used;
    }

    /** RIGHT did nothing, and this is not the menu or the folders (they open something that loads). */
    private boolean atRightEdge(View v) {
        if (v == null || v instanceof android.widget.EditText) return false;
        android.graphics.Rect r = new android.graphics.Rect();
        return v.getGlobalVisibleRect(r) && r.right > root.getWidth() / 3;
    }

    private static boolean isDpad(int code) {
        return code == android.view.KeyEvent.KEYCODE_DPAD_UP
                || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN
                || code == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                || code == android.view.KeyEvent.KEYCODE_DPAD_CENTER;
    }

    @Override protected void onResume() {
        super.onResume();
        App.foreground = true;
        if (shell != null) { shell.onResume(); checkVersion(); }
        MiniPlayer.attach(this, root);
    }

    @Override protected void onPause() {
        MoveMode.cancel();
        if (numbers != null) numbers.clear();
        MiniPlayer.stop();
        App.foreground = false;
        super.onPause();
    }

    private void route() {
        Models.Profile p = App.get().store.active();
        if (p == null) {
            // Nobody to tell what is new since last time.
            App.get().store.setLastSeenUpdateNotes(com.npiptv.app.data.UpdateChecker.installedVersionCode(this));
            showSetup();
        } else {
            if (App.get().source == null) App.get().useProfile(p);
            showShell();
        }
    }

    public void showSetup() {
        shell = null;
        applyTheme();
        MiniPlayer.stop();
        root.removeAllViews();
        SetupScreen setup = new SetupScreen(this, new SetupScreen.Listener() {
            @Override public void onReady() {
                Models.Profile p = App.get().store.active();
                App.get().useProfile(p);
                // Saved lists open at once; only a source without any is worth a screen of its own.
                // (A playlist is read again at every start, and never on this thread.)
                if (p.isXtream() && App.get().source.liveCount() > 0) showShell(); else showLoading(p);
            }
        });
        root.addView(setup.view());
    }

    /** The first thing a new user sees, and a row in the settings. */
    void chooseLanguage() {
        String[] names = new String[Lang.ALL.length];
        for (int i = 0; i < names.length; i++) names[i] = Lang.ALL[i][1];
        Dialogs.choose(this, Lang.t("Choose language"), names, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                String code = Lang.ALL[index][0];
                App.get().store.setLanguage(code);
                if (code.equals(Lang.current())) return;
                // Labels are read once per process, so start over in the new language.
                startActivity(android.content.Intent.makeRestartActivityTask(getComponentName()));
                Runtime.getRuntime().exit(0);
            }
        });
    }

    private void showLoading(Models.Profile p) {
        root.removeAllViews();
        LoadScreen load = new LoadScreen(this, p.name, App.get().source, new Runnable() {
            @Override public void run() { showShell(); }
        });
        root.addView(load.view());
        load.start();
    }

    /** Navigate to a shell screen from any child screen. */
    public void open(String id) {
        if (shell != null) shell.select(id);
    }

    private void applyTheme() {
        Ui.applyTheme(this);
        root.setBackgroundColor(Ui.BG);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Ui.BG));
    }

    public void showShell() {
        applyTheme();
        MiniPlayer.stop();
        root.removeAllViews();
        shell = new ShellView(this);
        com.npiptv.app.data.CatalogWarmup.schedule(this);
        root.addView(shell);
        shell.onResume();
        shell.warmGuide();
        checkVersion();
    }

    /** When the manifest was last asked for: at every start, then twice a day (a TV box may never close the app). */
    private static long versionCheckedAt;
    private static final long CHECK_EVERY = 12 * 3600_000L;

    /** A small box in the corner for some seconds; a tap opens the page where it is installed. */
    private void showUpdateNotice(String version) {
        final TextView t = Ui.text(this, "Version " + version + Lang.t(" is available\nSettings → About and updates"), 13, Ui.TEXT, true);
        t.setBackground(Ui.shape(Ui.BG_SOFT, 12, this, Ui.accent(this), 1));
        Ui.pad(t, 18, 12, 18, 12);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM | android.view.Gravity.END);
        lp.rightMargin = lp.bottomMargin = Ui.dp(this, 24);
        root.addView(t, lp);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { root.removeView(t); open("settings"); }
        });
        t.setFocusable(false);   // the remote keeps its place
        t.postDelayed(new Runnable() { @Override public void run() { root.removeView(t); } }, 10_000);
    }

    /**
     * Tells when there is a newer version, and shows "Vad är nytt i X" once after an update. Runs only after the shell is on
     * screen; the manifest is fetched in the background.
     *
     * The version is marked as seen only when the box is actually shown (or when the
     * manifest proves there is nothing to show for it). Network errors or a manifest
     * still pointing at an older version (CDN lag) leave it unmarked, so the next
     * start tries again silently. Since marking happens right before the dialog
     * opens and the check runs once per process, the box can never pop up twice.
     */
    private void checkVersion() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (versionCheckedAt != 0 && now - versionCheckedAt < CHECK_EVERY) return;
        final com.npiptv.app.data.Store store = App.get().store;
        final int code = com.npiptv.app.data.UpdateChecker.installedVersionCode(this);
        if (code <= 0) return;
        // Fresh install (or cleared data): there is no earlier version to compare with,
        // so just remember it and never greet a brand new user with "what is new".
        if (store.profiles().isEmpty()) {
            store.setLastSeenUpdateNotes(code);
            return;
        }
        versionCheckedAt = now;
        App.get().bg(new App.Job<com.npiptv.app.data.UpdateChecker.Info>() {
            @Override public com.npiptv.app.data.UpdateChecker.Info run() {
                return com.npiptv.app.data.UpdateChecker.fetch();
            }
        }, new App.Done<com.npiptv.app.data.UpdateChecker.Info>() {
            @Override public void done(com.npiptv.app.data.UpdateChecker.Info info, Exception error) {
                if (info == null) return;                       // offline/fel: försök nästa start
                if (info.versionCode > code && App.foreground && !isFinishing() && !isDestroyed() && shell != null) {
                    showUpdateNotice(info.versionName);
                }
                if (info.versionCode < code) return;            // manifestet ligger efter: försök igen
                if (code <= store.lastSeenUpdateNotes()) return;
                // Manifest for a newer version: those notes are not about what is installed.
                if (info.versionCode != code) {
                    store.setLastSeenUpdateNotes(code);
                    return;
                }
                String notes = info.notes == null ? "" : info.notes.trim();
                if (notes.isEmpty()) {
                    store.setLastSeenUpdateNotes(code);
                    return;
                }
                String name = info.versionName == null || info.versionName.isEmpty()
                        ? com.npiptv.app.data.UpdateChecker.installedVersionName(MainActivity.this)
                        : info.versionName;
                store.setUpdateNotes(name, notes);
                // Only mark it as seen when the box is really shown. If the app went
                // to the background (player, another dialog) the next start retries.
                if (!App.foreground) return;
                if (isFinishing() || shell == null) return;
                if (isDestroyed()) return;
                store.setLastSeenUpdateNotes(code);
                try {
                    Dialogs.details(MainActivity.this, Lang.t("What is new in ") + name, "", notes,
                            null, null, null, null);
                } catch (Exception ignored) {}
            }
        });
    }

    @Override public void onBackPressed() {
        if (MiniPlayer.isVisible()) {
            MiniPlayer.stop();
            return;
        }
        if (shell != null && shell.handleBack()) return;
        // "Byt eller lägg till källa" without choosing one.
        if (shell == null && App.get().store.active() != null) { route(); return; }
        long now = SystemClock.elapsedRealtime();
        if (backPressedAt != 0 && now - backPressedAt <= BACK_WINDOW_MS) {
            finish();
            return;
        }
        backPressedAt = now;
        Toast.makeText(this, Lang.t("Press Back again to exit"), Toast.LENGTH_SHORT).show();
    }

    @Override protected void onDestroy() {
        MatchActions.cancelOpen();
        MiniPlayer.stop();
        super.onDestroy();
    }
}
