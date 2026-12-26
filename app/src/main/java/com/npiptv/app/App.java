package com.npiptv.app;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import com.npiptv.app.data.Epg;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.data.M3uSource;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Store;
import com.npiptv.app.data.Util;
import com.npiptv.app.ui.Ui;
import com.npiptv.app.data.XtreamSource;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class App extends Application {
    private static App instance;

    /** Set by the player so the channel test can slow down during playback. */
    public static volatile boolean playerOpen;
    /** Several channels side by side, see MultiActivity. */
    public static volatile boolean multiOpen;
    /** False while the app is in the background; screens stop polling then. */
    public static volatile boolean foreground = true;

    public Store store;
    public Source source;
    public Epg epg;

    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        measureMemory();
        store = Store.get(this);
        String lang = store.language();
        // Everyone who had the app before there was a choice has it in Swedish.
        if (lang.isEmpty() && !store.profiles().isEmpty()) store.setLanguage(lang = "sv");
        Lang.load(this, lang);
        com.npiptv.app.data.Net.use(store.proxy());
        Ui.applyTheme(this);
        epg = Epg.get(this);
        installCrashLog();
        final Runnable recordings = com.npiptv.app.data.TimeShift.sweep(this);
        io.execute(new Runnable() {
            @Override public void run() {
                recordings.run();
                com.npiptv.app.data.MediaCache.sweep(App.this);
                com.npiptv.app.data.Leftovers.sweep(App.this, System.currentTimeMillis());
            }
        });
    }

    /** Under about 2.5 GB in all: smaller buffer and fewer pictures in memory. */
    public static boolean smallMemory;

    private void measureMemory() {
        android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);
        smallMemory = m.totalMem < 2_500_000_000L;
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) com.npiptv.app.ui.Images.trim();
    }

    /** Last source/network error, kept for the diagnostics view and support. */
    public static volatile String lastError = "";

    public static void logError(final String tag, final Throwable t) {
        String msg = t == null ? "" : (t.getMessage() == null
                ? t.getClass().getSimpleName() : t.getMessage());
        final String line = Util.clock() + "  " + tag + ": " + msg;
        lastError = line;   // in memory right away; the file write happens off the caller's thread
        try {
            ERROR_LOG.execute(new Runnable() {
                @Override public void run() {
                    try {
                        File f = new File(get().getFilesDir(), "last_error.txt");
                        FileWriter w = new FileWriter(f, true);
                        w.write(line + "\n");
                        w.close();
                        if (f.length() > 64 * 1024) {
                            FileWriter reset = new FileWriter(f, false);
                            reset.write(line + "\n");
                            reset.close();
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /** Single daemon thread: errors are written in order, and never keep the process alive. */
    private static final ExecutorService ERROR_LOG = Executors.newSingleThreadExecutor(
            new java.util.concurrent.ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "np-errorlog");
                    t.setDaemon(true);
                    return t;
                }
            });

    private void installCrashLog() {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread thread, Throwable error) {
                try {
                    StringWriter sw = new StringWriter();
                    PrintWriter pw = new PrintWriter(sw);
                    pw.println(Util.clock() + "  " + thread.getName());
                    error.printStackTrace(pw);
                    pw.flush();
                    File f = new File(getFilesDir(), "last_crash.txt");
                    FileWriter w = new FileWriter(f, false);
                    w.write(sw.toString());
                    w.close();
                } catch (Throwable ignored) {}
                if (previous != null) previous.uncaughtException(thread, error);
            }
        });
    }

    public static App get() { return instance; }

    public static Source createSource(Models.Profile p) {
        if (p == null) return null;
        return p.isXtream() ? new XtreamSource(p) : new M3uSource(p);
    }

    /** Set the active source and start warming the EPG cache. */
    public void useProfile(Models.Profile p) {
        source = createSource(p);
        String u = p == null ? "" : (p.epgUrl != null && !p.epgUrl.isEmpty() ? p.epgUrl : (source != null ? source.epgUrl() : ""));
        epg.reset(u);
        try { HealthTest.get(this).refresh(); } catch (Exception ignored) {}
        try {
            HealthTest health = HealthTest.get(this);
            if (!health.isRunning()) health.refresh();
        } catch (Exception ignored) {}
    }

    public ExecutorService io() { return io; }

    public void ui(Runnable r) { main.post(r); }

    public interface Job<T> { T run() throws Exception; }
    public interface Done<T> { void done(T value, Exception error); }

    /** Cleans the channel list again (setting, guide or channel test changed) and refreshes the screens. */
    public void tidy() {
        final Source s = source;
        if (s == null) return;
        bg(new Job<Boolean>() {
            @Override public Boolean run() throws Exception { synchronized (App.this) { return s.tidy(); } }
        }, new Done<Boolean>() {
            @Override public void done(Boolean changed, Exception e) {
                if (e != null) logError("tidy", e);
                else if (changed) store.touchHidden();
            }
        });
    }

    public <T> void bg(final Job<T> job, final Done<T> done) {
        io.execute(new Runnable() {
            @Override public void run() {
                T value = null;
                Exception err = null;
                try { value = job.run(); }
                catch (Throwable t) {
                    err = t instanceof Exception ? (Exception) t
                            : new Exception(t.getClass().getSimpleName());
                }
                final T v = value;
                final Exception e2 = err;
                if (done != null) main.post(new Runnable() {
                    @Override public void run() { done.done(v, e2); }
                });
            }
        });
    }
}
