package com.npiptv.app.data;

import com.npiptv.app.Lang;

import android.content.Context;

import com.npiptv.app.App;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Background channel test, ported in behavior from the old Tizen client:
 * small ranged requests against every live stream, latency measurement,
 * persistent results and a resumable queue. It never downloads the whole stream.
 */
public final class HealthTest {
    private static HealthTest instance;

    public static final class Result {
        public String state = "";   // ok | slow | bad | unclear
        public long ms;
        public String code = "";

        public String label() {
            if ("unclear".equals(state)) {
                return Lang.t("Uncertain (") + (code == null || code.isEmpty() || "0".equals(code) ? Lang.t("no answer")
                        : "tom".equals(code) ? Lang.t("empty answer") : "spellista".equals(code) ? Lang.t("the playlist could not be read")
                        : Lang.t("code ") + code) + ")";
            }
            if ("timeout".equals(code)) return Lang.t("No data (timeout)");
            if ("404".equals(code) || "410".equals(code)) return Lang.t("Not on the server (") + code + ")";
            if ("fel".equals(code)) return Lang.t("Unknown error");
            if ("ingen-url".equals(code)) return Lang.t("No address");
            if ("ingen-kalla".equals(code)) return Lang.t("No account selected");
            if (code != null && code.contains(" ")) return Lang.t("Error: ") + code;
            return Lang.t("Error ") + (code == null ? "" : code);
        }
    }

    public static final class Counts {
        public int ok, slow, bad, unclear;
        public int total() { return ok + slow + bad + unclear; }
    }

    /** Same as the player: some panels answer differently depending on the client. */
    private static final String UA = "NPIPTV/1.0 (Android)";

    private final Store store;
    private String account;
    private final ExecutorService pool = Executors.newFixedThreadPool(16);
    private final ExecutorService saver = Executors.newSingleThreadExecutor();
    private boolean saveQueued;
    private long saveEpoch;
    /** Stream ids of the current run, in test order. Channel objects are not kept. */
    private final List<String> order = new ArrayList<>();
    /** Channels handed over directly by startSubset() (small lists); null for id-based runs. */
    private volatile java.util.Map<String, Models.Channel> pinned;

    /* Channel objects of the ids being tested are read from the catalogue in chunks
       of CHUNK as the cursor advances; only a few chunks are held at any time. */
    private static final int CHUNK = 300;
    private static final int MAX_CHUNKS = 3;
    private final Object chunkLock = new Object();
    private final java.util.Set<Integer> chunkLoading = new java.util.HashSet<>();
    private final java.util.Map<Integer, Long> chunkEmptyAt = new java.util.HashMap<>();
    /** Source of the current run, read once at start. */
    private volatile Source runSource;
    private final java.util.LinkedHashMap<Integer, java.util.Map<String, Models.Channel>> chunks =
            new java.util.LinkedHashMap<>();
    private int chunkGen = -1;

    private int cursor, end, active, generation, saveTick, runDone;
    private long runStartAt;
    private long lastSaveAt;
    /* Results: one id set per state (no per-entry objects). Only bad/unclear keep
       their latency and code, because the broken-channels list shows them. */
    private static final class Info {
        final long ms; final String code;
        Info(long ms, String code) { this.ms = ms; this.code = code == null ? "" : code; }
    }
    private java.util.Set<String> okSet = new java.util.HashSet<>();
    private java.util.Set<String> slowSet = new java.util.HashSet<>();
    private java.util.Set<String> badSet = new java.util.HashSet<>();
    private java.util.Set<String> unclearSet = new java.util.HashSet<>();
    private java.util.Map<String, Info> badInfo = new java.util.HashMap<>();
    private long msSum;
    private int msCount;
    private boolean running, paused, partialRun;
    private volatile boolean loaded, loading;
    private long version;

    /* ---- per-run stream fallback state (the tester must not call a channel
       broken when another host serves it). ---- */
    private String originHost = "";
    private int originFails;
    private java.util.List<String> runHosts;
    private final java.util.Set<String> deadHosts = new java.util.HashSet<>();
    private final java.util.Map<String, Integer> hostFails = new java.util.HashMap<>();

    /** Streams the account allows at once (0 = unknown), and the limit after "busy" answers. */
    private int maxStreams, adaptive;
    private long busyUntil;
    /** Network failures in a row: from FAILS_DOWN on the server is down, not the channels. */
    private final List<String> failStreak = new ArrayList<>();
    private static final int FAILS_DOWN = 10;
    private final java.util.concurrent.ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor();
    private boolean pumpQueued;

    /** Why the running test goes slowly or waits; "" when it does not. */
    public synchronized String note() {
        if (!running || paused) return "";
        if (failStreak.size() >= FAILS_DOWN) return Lang.t("the server does not answer, trying slowly");
        if (slots() == 0) return Lang.t("waiting while you watch");
        if (System.currentTimeMillis() < busyUntil) return Lang.t("the server is busy, slowing down");
        return !store.healthPing() && maxStreams > 0 && maxStreams < store.healthConcurrency()
                ? Lang.t("the account allows ") + maxStreams + (maxStreams == 1 ? Lang.t(" stream") : Lang.n(maxStreams, " streams")) : "";
    }

    /** How many channels may be probed right now. */
    private int slots() {
        boolean watching = App.playerOpen || App.multiOpen || com.npiptv.app.ui.MiniPlayer.isVisible();
        int limit = Math.min(16, Math.max(1, store.healthConcurrency()));
        if (adaptive > 0) limit = Math.min(limit, adaptive);
        if (failStreak.size() >= FAILS_DOWN) limit = 1;
        // The quick test holds a stream so briefly that it only yields to someone watching; a full server slows it down.
        if (maxStreams > 0 && (watching || !store.healthPing())) limit = Math.min(limit, App.multiOpen ? 0 : watching ? maxStreams - 1 : maxStreams);
        return watching ? Math.min(limit, 2) : limit;
    }

    private void resetHostState() {
        adaptive = 0;
        busyUntil = 0;
        failStreak.clear();
        originHost = "";
        originFails = 0;
        runHosts = null;
        deadHosts.clear();
        hostFails.clear();
    }

    private HealthTest(Context c) {
        store = Store.get(c);
        account = store.healthAccount();
        startLoad();
    }

    public boolean isLoaded() { return loaded; }

    /** Reads the saved result file on a worker thread so the UI never parses it. */
    private synchronized void startLoad() {
        if (loading) return;
        loading = true;
        final String acct = store.healthAccount();
        new Thread(new Runnable() {
            @Override public void run() {
                Data parsed = readData(acct);
                synchronized (HealthTest.this) {
                    loading = false;
                    // reload() was faster and a test may already run on its result.
                    if (loaded && acct.equals(account)) return;
                    if (!acct.equals(store.healthAccount())) {
                        startLoad();
                        return;
                    }
                    account = acct;
                    applyData(parsed);
                    cursor = Math.max(store.healthCursor(), resultCount());
                    end = 0;
                    runDone = 0;
                    active = 0;
                    loaded = true;
                    version++;
                    generation++;
                }
            }
        }, "health-load").start();
    }

    public static synchronized HealthTest get(Context c) {
        if (instance == null) instance = new HealthTest(c);
        return instance;
    }

    private synchronized void reload() {
        applyData(readData(store.healthAccount()));
        cursor = Math.max(store.healthCursor(), resultCount());
        end = 0;
        runDone = 0;
        running = false;
        paused = false;
        active = 0;
        loaded = true;
        version++;
        generation++;
    }

    private synchronized void ensureAccount() {
        String current = store.healthAccount();
        if (!current.equals(account)) {
            account = current;
            reload();
        }
    }

    /* ---- compact persistence: health_xxx.txt, one line per id ----
       "#H<TAB>msSum<TAB>msCount" first, then "o|s<TAB>id" and "b|u<TAB>id<TAB>ms<TAB>code". */

    private static final class Data {
        final java.util.Set<String> ok = new java.util.HashSet<>();
        final java.util.Set<String> slow = new java.util.HashSet<>();
        final java.util.Set<String> bad = new java.util.HashSet<>();
        final java.util.Set<String> unclear = new java.util.HashSet<>();
        final java.util.Map<String, Info> info = new java.util.HashMap<>();
        long msSum;
        int msCount;
    }

    private int resultCount() {
        return okSet.size() + slowSet.size() + badSet.size() + unclearSet.size();
    }

    private void applyData(Data d) {
        okSet = d.ok; slowSet = d.slow; badSet = d.bad; unclearSet = d.unclear;
        badInfo = d.info;
        msSum = d.msSum;
        msCount = d.msCount;
    }

    private void clearResults() {
        applyData(new Data());
    }

    /** Reads the compact file; migrates the old JSON file once when it is missing. */
    private Data readData(String prefix) {
        Data d = new Data();
        File f = store.healthTextFile(prefix);
        if (f.exists()) {
            BufferedReader in = null;
            try {
                in = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"), 64 * 1024);
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    String[] p = line.split("\t", 4);
                    char k = p[0].charAt(0);
                    if (k == '#') {
                        if (p.length >= 3) {
                            try { d.msSum = Long.parseLong(p[1]); d.msCount = Integer.parseInt(p[2]); }
                            catch (NumberFormatException ignored) {}
                        }
                    } else if (p.length >= 2) {
                        if (k == 'o') d.ok.add(p[1]);
                        else if (k == 's') d.slow.add(p[1]);
                        else if (k == 'b' || k == 'u') {
                            // Older versions marked busy servers as broken channels.
                            if (k == 'b' && p.length > 3 && inconclusive(p[3])) k = 'u';
                            (k == 'b' ? d.bad : d.unclear).add(p[1]);
                            long ms = 0;
                            try { if (p.length > 2) ms = Long.parseLong(p[2]); } catch (NumberFormatException ignored) {}
                            d.info.put(p[1], new Info(ms, p.length > 3 ? p[3] : ""));
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (in != null) try { in.close(); } catch (Exception ignored) {}
            }
            return d;
        }
        // One-time migration from the old JSON blob.
        try {
            String raw = store.healthJson(prefix);
            if (raw != null && raw.length() > 2) {
                JSONObject results = new JSONObject(raw);
                java.util.Iterator<String> it = results.keys();
                while (it.hasNext()) {
                    String id = it.next();
                    JSONObject o = results.optJSONObject(id);
                    if (o == null) continue;
                    String st = o.optString("s", "");
                    long ms = o.optLong("ms", 0);
                    if (ms > 0) { d.msSum += ms; d.msCount++; }
                    if ("ok".equals(st)) d.ok.add(id);
                    else if ("slow".equals(st)) d.slow.add(id);
                    else if ("bad".equals(st) || "unclear".equals(st)) {
                        ("bad".equals(st) ? d.bad : d.unclear).add(id);
                        d.info.put(id, new Info(ms, o.optString("code", "")));
                    }
                }
                // The old JSON is removed only once the new file is safely written.
                if (writeData(prefix, snapshotOf(d)) && store.healthTextFile(prefix).exists()) {
                    store.deleteHealthJson(prefix);
                }
            }
        } catch (Exception ignored) {}
        return d;
    }

    /** Cheap, lock-free view handed to the writer thread (arrays, not live sets). */
    private static final class Snap {
        String[] ok, slow, bad, unclear;
        Info[] badInfo, unclearInfo;
        long msSum; int msCount;
    }

    private static Snap snapshotOf(Data d) {
        Snap sn = new Snap();
        sn.ok = d.ok.toArray(new String[0]);
        sn.slow = d.slow.toArray(new String[0]);
        sn.bad = d.bad.toArray(new String[0]);
        sn.unclear = d.unclear.toArray(new String[0]);
        sn.badInfo = infoFor(sn.bad, d.info);
        sn.unclearInfo = infoFor(sn.unclear, d.info);
        sn.msSum = d.msSum; sn.msCount = d.msCount;
        return sn;
    }

    private static Info[] infoFor(String[] ids, java.util.Map<String, Info> info) {
        Info[] out = new Info[ids.length];
        for (int i = 0; i < ids.length; i++) out[i] = info.get(ids[i]);
        return out;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** Buffered write to a .tmp file, then rename. */
    private boolean writeData(String prefix, Snap sn) {
        File f = store.healthTextFile(prefix);
        File tmp = new File(f.getPath() + ".tmp");
        BufferedWriter w = null;
        try {
            w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"), 64 * 1024);
            w.write("#H\t" + sn.msSum + "\t" + sn.msCount + "\n");
            for (String id : sn.ok) { w.write("o\t"); w.write(clean(id)); w.write('\n'); }
            for (String id : sn.slow) { w.write("s\t"); w.write(clean(id)); w.write('\n'); }
            for (int i = 0; i < sn.bad.length; i++) writeBad(w, 'b', sn.bad[i], sn.badInfo[i]);
            for (int i = 0; i < sn.unclear.length; i++) writeBad(w, 'u', sn.unclear[i], sn.unclearInfo[i]);
            w.close();
            w = null;
            // rename replaces the old file atomically (POSIX): the old results stay
            // intact until the new file is complete. Delete only as a last resort.
            if (tmp.renameTo(f)) return true;
            if (f.exists() && f.delete() && tmp.renameTo(f)) return true;
            tmp.delete();
            return false;
        } catch (Exception e) {
            if (w != null) try { w.close(); } catch (Exception ignored) {}
            tmp.delete();
            return false;
        }
    }

    private static void writeBad(BufferedWriter w, char k, String id, Info in) throws IOException {
        w.write(k); w.write('\t'); w.write(clean(id)); w.write('\t');
        w.write(String.valueOf(in == null ? 0 : in.ms)); w.write('\t');
        w.write(clean(in == null ? "" : in.code)); w.write('\n');
    }

    /** Fast state lookup for bulk views (the channel guide checks every channel). */
    public synchronized String state(String id) {
        if (!loaded || id == null) return "";
        if (okSet.contains(id)) return "ok";
        if (slowSet.contains(id)) return "slow";
        if (badSet.contains(id)) return "bad";
        if (unclearSet.contains(id)) return "unclear";
        return "";
    }

    public synchronized java.util.Set<String> badIds() {
        java.util.Set<String> out = new java.util.HashSet<>(badSet);
        out.addAll(unclearSet);
        return out;
    }

    /** True only for channels the test marked as broken (not "unclear"). */
    public synchronized boolean isBroken(String id) {
        return loaded && id != null && badSet.contains(id);
    }

    /** Copy of the broken ids, for bulk filtering on a worker thread. */
    public synchronized java.util.Set<String> brokenIds() {
        return new java.util.HashSet<>(badSet);
    }

    private void removeResult(String id) {
        okSet.remove(id); slowSet.remove(id); badSet.remove(id); unclearSet.remove(id);
        badInfo.remove(id);
    }

    public synchronized void refresh() {
        String current = store.healthAccount();
        // Another source was chosen: going on would test the old channels against the new server.
        if (running && !current.equals(account)) stop();
        if (running) return;
        if (!current.equals(account)) {
            account = current;
            order.clear();
            loaded = false;
            clearResults();
            cursor = 0;
            version++;
        }
        if (!loaded && !loading) startLoad();
    }

    public synchronized long version() { return version; }


    public synchronized Result get(String id) {
        if (!loaded) return null;
        String st = state(id);
        if (st.isEmpty()) return null;
        Result r = new Result();
        r.state = st;
        Info in = badInfo.get(id);
        if (in != null) { r.ms = in.ms; r.code = in.code; }
        return r;
    }

    public synchronized Counts counts() {
        Counts c = new Counts();
        if (!loaded) return c;
        c.ok = okSet.size();
        c.slow = slowSet.size();
        c.bad = badSet.size();
        c.unclear = unclearSet.size();
        return c;
    }

    public synchronized boolean isRunning() { return running; }
    public synchronized boolean isPaused() { return paused; }
    public synchronized int processed() { return cursor; }
    public synchronized int total() {
        if (!order.isEmpty()) return order.size();
        return Math.max(store.healthTotal(), resultCount());
    }
    public synchronized int active() { return active; }
    public synchronized int runDone() { return runDone; }

    /** Average probe time from saved results (0 when nothing is measured yet). */
    public synchronized long avgProbeMs() {
        return msCount <= 0 ? 0 : msSum / msCount;
    }

    /** Rough remaining time, based on the average probe time of this run. */
    public synchronized long etaMs() {
        if (!running || runDone <= 0 || runStartAt <= 0) return -1;
        long elapsed = System.currentTimeMillis() - runStartAt;
        int remaining = Math.max(0, (end - cursor) + active);
        if (remaining == 0) return 0;
        return (elapsed / runDone) * remaining;
    }

    /**
     * Starts a new run over the given stream ids, resuming the saved cursor when the
     * list is unchanged. Channels are looked up in the catalogue while the run goes.
     */
    public synchronized void start(List<String> all, boolean onlyBroken) {
        ensureAccount();
        if (!loaded) reload();
        if (running) return;
        generation++;
        order.clear();
        pinned = null;
        runSource = App.get().source;
        partialRun = onlyBroken;
        if (onlyBroken) {
            for (String id : all) {
                Result r = get(id);
                if (r != null && ("bad".equals(r.state) || "unclear".equals(r.state))) order.add(id);
            }
            cursor = 0;
        } else {
            order.addAll(all);
            int saved = store.healthCursor();
            int savedTotal = store.healthTotal();
            boolean resume = saved > 0 && saved < order.size()
                    && (savedTotal == 0 || savedTotal == order.size());
            cursor = resume ? saved : 0;
        }
        if (order.isEmpty()) {
            running = false;
            end = 0;
            runDone = 0;
            return;
        }
        int cap = store.healthMaxRun();
        end = cap <= 0 ? order.size() : Math.min(order.size(), cursor + cap);
        runDone = 0;
        active = 0;
        runStartAt = System.currentTimeMillis();
        resetHostState();
        running = true;
        paused = false;
        begin(generation);
    }

    /** Test only a subset (a category, a sport or a single channel). */
    public synchronized boolean startSubset(List<Models.Channel> subset) {
        ensureAccount();
        if (running) return false;
        if (!loaded) reload();
        if (subset == null || subset.isEmpty()) return false;
        generation++;
        order.clear();
        runSource = App.get().source;
        java.util.Map<String, Models.Channel> pin = new java.util.HashMap<>();
        for (Models.Channel ch : subset) {
            if (pin.put(ch.id, ch) == null) order.add(ch.id);
        }
        pinned = pin;
        cursor = 0;
        end = order.size();
        runDone = 0;
        active = 0;
        saveTick = 0;
        runStartAt = System.currentTimeMillis();
        partialRun = true;
        runStartAt = System.currentTimeMillis();
        resetHostState();
        running = true;
        paused = false;
        begin(generation);
        return true;
    }

    public synchronized void pause() {
        if (!running) return;
        paused = true;
        save();
    }

    public synchronized void resume() {
        if (!running) return;
        if (runStartAt <= 0) runStartAt = System.currentTimeMillis();
        paused = false;
        pump(generation);
    }

    public synchronized void stop() {
        generation++;
        boolean had = running || !order.isEmpty() || cursor > 0;
        running = false;
        paused = false;
        active = 0;
        // Requests on their way hold the account's streams: close them.
        final List<HttpURLConnection> now;
        synchronized (OPEN) { now = new ArrayList<>(OPEN); }
        if (!now.isEmpty()) saver.execute(new Runnable() {
            @Override public void run() {
                for (HttpURLConnection c : now) try { c.disconnect(); } catch (Exception ignored) {}
            }
        });
        if (had) save();
    }

    public synchronized void resetAll() {
        ensureAccount();
        generation++;
        running = false;
        paused = false;
        cursor = 0;
        end = 0;
        active = 0;
        runDone = 0;
        clearResults();
        version++;
        saveEpoch++;
        store.clearHealth();
        store.setHealthProgress(0, 0);
    }

    /** Nothing else wakes the queue while it waits for the player or a busy server. */
    private void pumpLater(final int gen, long delay) {
        if (pumpQueued) return;
        pumpQueued = true;
        timer.schedule(new Runnable() {
            @Override public void run() {
                synchronized (HealthTest.this) {
                    pumpQueued = false;
                    if (gen == generation) pump(gen);
                }
            }
        }, delay, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    /** Asks the panel for its stream limit, then starts probing. */
    private void begin(final int gen) {
        final Source s = runSource;
        pool.execute(new Runnable() {
            @Override public void run() {
                int max = 0;
                try { if (s != null) max = s.maxConnections(); } catch (Exception ignored) {}
                synchronized (HealthTest.this) {
                    if (gen != generation) return;
                    maxStreams = max;
                    pump(gen);
                }
            }
        });
    }

    private synchronized void pump(final int gen) {
        if (!running || paused) return;
        int limit = slots();
        if (limit == 0 || System.currentTimeMillis() < busyUntil) {
            pumpLater(gen, Math.max(1500, busyUntil - System.currentTimeMillis()));
            return;
        }
        while (active < limit && cursor < end) {
            final int idx = cursor;
            final String id = order.get(cursor);
            cursor++;
            active++;
            pool.execute(new Runnable() {
                @Override public void run() {
                    RUN.set(gen);
                    Models.Channel ch = channelFor(idx, id, gen);
                    // A channel that vanished from the catalogue is skipped, not marked bad.
                    Result r = ch == null ? null : probeChannel(ch);
                    synchronized (HealthTest.this) {
                        if (gen != generation) return;
                        active--;
                        runDone++;
                        if (r != null) {
                            trackFailures(id, r);
                            putResult(id, r);
                        }
                        saveTick++;
                        long now = System.currentTimeMillis();
                        if (saveTick >= 400 || now - lastSaveAt > 30000) {
                            saveTick = 0;
                            lastSaveAt = now;
                            save();
                        }
                        if (cursor >= end && active == 0) {
                            running = false;
                            completed();
                        } else {
                            pump(gen);
                        }
                    }
                }
            });
        }
        if (cursor >= end && active == 0 && running) {
            running = false;
                            completed();
        }
    }

    private void completed() {
        // With a limit on the number of channels this was only a part of them.
        if (!partialRun && end >= order.size()) store.setHealthCompletedAt(System.currentTimeMillis());
        App.get().tidy();
        save();
    }

    /** The channel for position {@code idx} of the run: pinned object or a chunked DB read. */
    private Models.Channel channelFor(int idx, String id, int gen) {
        java.util.Map<String, Models.Channel> pin = pinned;
        if (pin != null) return pin.get(id);
        int key = idx / CHUNK;
        java.util.Map<String, Models.Channel> part;
        List<String> ids = null;
        synchronized (chunkLock) {
            while (true) {
                if (chunkGen != gen) {
                    chunks.clear();
                    chunkEmptyAt.clear();
                    chunkLoading.clear();
                    chunkGen = gen;
                }
                part = chunks.get(key);
                if (part != null) return part.get(id);
                Long emptyAt = chunkEmptyAt.get(key);
                if (emptyAt != null && System.currentTimeMillis() - emptyAt < 3000) return null;
                if (!chunkLoading.contains(key)) break;
                // Another worker is reading this chunk: wait for it (releases chunkLock).
                try { chunkLock.wait(500); } catch (InterruptedException ie) { return null; }
                if (gen != generation) return null;
            }
            chunkLoading.add(key);
        }
        // The catalogue read (which may even trigger a sync) runs without chunkLock.
        part = new java.util.HashMap<>();
        try {
            synchronized (this) {
                if (gen != generation) return null;
                ids = new ArrayList<>(order.subList(key * CHUNK,
                        Math.min(order.size(), (key + 1) * CHUNK)));
            }
            Source s = runSource != null ? runSource : App.get().source;
            if (s != null) for (Models.Channel ch : s.liveByIds(ids)) part.put(ch.id, ch);
        } catch (Exception ignored) {
        } finally {
            synchronized (chunkLock) {
                chunkLoading.remove(key);
                if (chunkGen == gen) {
                    // An empty answer for a non-empty id list is a failed (or racing)
                    // read: never cache it as "these channels do not exist".
                    if (!part.isEmpty() || ids == null || ids.isEmpty()) {
                        chunks.put(key, part);
                        chunkEmptyAt.remove(key);
                        while (chunks.size() > MAX_CHUNKS) {
                            java.util.Iterator<Integer> it = chunks.keySet().iterator();
                            it.next();
                            it.remove();
                        }
                    } else {
                        chunkEmptyAt.put(key, System.currentTimeMillis());
                    }
                }
                chunkLock.notifyAll();
            }
        }
        return part.get(id);
    }

    /** Many network failures in a row mean the server is down: none of them is proof of a bad channel. */
    private void trackFailures(String id, Result r) {
        boolean network = "timeout".equals(r.code) || "0".equals(r.code);
        if (!network) { failStreak.clear(); return; }
        failStreak.add(id);
        if (failStreak.size() < FAILS_DOWN) return;
        r.state = "unclear";
        if (failStreak.size() == FAILS_DOWN) {
            for (String old : failStreak) if (badSet.remove(old)) unclearSet.add(old);
        }
        busyUntil = System.currentTimeMillis() + 5000;
    }

    private void putResult(String id, Result r) {
        version++;
        removeResult(id);
        String st = r.state == null ? "" : r.state;
        if (adaptive > 0 && isPlayable(r) && ++goodRun >= 20) { adaptive++; goodRun = 0; }
        if ("ok".equals(st)) okSet.add(id);
        else if ("slow".equals(st)) slowSet.add(id);
        else if ("bad".equals(st)) { badSet.add(id); badInfo.put(id, new Info(r.ms, r.code)); }
        else if ("unclear".equals(st)) { unclearSet.add(id); badInfo.put(id, new Info(r.ms, r.code)); }
        if (r.ms > 0) { msSum += r.ms; msCount++; }
    }

    /** Writes the results from a worker thread; the lock is held only to copy one set at a time. */
    private synchronized void save() {
        if (saveQueued) return;
        saveQueued = true;
        final String prefix = account;
        final boolean partial = partialRun;
        final long epoch = saveEpoch;
        saver.execute(new Runnable() {
            @Override public void run() {
                Snap sn = new Snap();
                int savedCursor, savedTotal;
                // One block: a channel moved between sets (bad -> ok on retest) must be
                // seen in exactly one of them. Only reference arrays are copied here.
                synchronized (HealthTest.this) {
                    saveQueued = false;
                    // Another source was chosen meanwhile: these are not its results.
                    if (epoch != saveEpoch || !prefix.equals(account)) return;
                    sn.ok = okSet.toArray(new String[0]);
                    sn.slow = slowSet.toArray(new String[0]);
                    sn.bad = badSet.toArray(new String[0]);
                    sn.unclear = unclearSet.toArray(new String[0]);
                    sn.badInfo = infoFor(sn.bad, badInfo);
                    sn.unclearInfo = infoFor(sn.unclear, badInfo);
                    sn.msSum = msSum;
                    sn.msCount = msCount;
                    savedCursor = cursor;
                    savedTotal = order.size();
                }
                try {
                    // Progress is only recorded for results that really reached the disk.
                    if (writeData(prefix, sn) && !partial) {
                        store.setHealthProgress(prefix, savedCursor, savedTotal);
                    }
                } catch (Exception ignored) {}
            }
        });
    }

    /**
     * One channel. The original URL is tried first; when it fails the other
     * hosts configured under STREAM-FALLBACK are tried before the channel is
     * reported as broken, and the host that answered is remembered so playback
     * starts there. Nothing else in the app changes.
     */
    private Result probeChannel(Models.Channel ch) {
        Source s = runSource != null ? runSource : App.get().source;
        if (s == null) return result("bad", 0, "ingen-kalla");
        String url = s.liveUrl(ch);
        if (url == null || url.trim().isEmpty()) return result("bad", 0, "ingen-url");

        int timeout = Math.max(3, store.healthTimeout());
        java.util.List<String> hosts = fallbackHostsCached();
        boolean originFirst;
        synchronized (this) {
            if (originHost.isEmpty()) originHost = Util.hostOf(url);
            originFirst = originFails < 12;
        }

        Result r = null;
        if (originFirst) {
            r = probe(url, timeout);
            if (isPlayable(r)) {
                countOrigin(true);
                return r;
            }
            countOrigin(false);
        }

        // Same channel, other host: same path and query, different authority.
        for (String h : hosts) {
            if (dead(h)) continue;
            String swapped = Util.swapHost(url, h);
            if (swapped == null || swapped.equals(url)) continue;
            Result rf = probe(swapped, Math.min(timeout, 6));
            if (isPlayable(rf)) {
                hostWorked(h);
                try {
                    synchronized (HealthTest.this) {
                        store.setWorkingHost(ch.id, Util.hostOf(swapped));
                    }
                } catch (Exception ignored) {}
                return rf;
            }
            hostFailed(h);
        }

        if (r == null) {
            // Source host has been failing for a while; check it last.
            r = probe(url, timeout);
            if (isPlayable(r)) { countOrigin(true); return r; }
            countOrigin(false);
        }

        // HLS may be missing while the plain stream works (the player falls back the same way).
        if (!inconclusive(r.code)) {
            String alt = s.liveUrlAlt(ch);
            if (alt != null && !alt.trim().isEmpty() && !alt.equals(url)) {
                Result r2 = probeOnce(alt, Math.min(timeout, 6));
                if (isPlayable(r2)) { countOrigin(true); return r2; }
                if ("unclear".equals(r2.state)) return r2;
            }
        }
        return r;
    }

    private static boolean isPlayable(Result r) {
        return r != null && ("ok".equals(r.state) || "slow".equals(r.state));
    }

    private synchronized void countOrigin(boolean ok) {
        if (ok) originFails = 0;
        else if (originFails < 1000) originFails++;
    }

    private synchronized boolean dead(String host) {
        return host == null || deadHosts.contains(host);
    }

    private synchronized void hostWorked(String host) {
        hostFails.remove(host);
        deadHosts.remove(host);
    }

    private synchronized void hostFailed(String host) {
        if (host == null) return;
        Integer n = hostFails.get(host);
        n = n == null ? 1 : n + 1;
        hostFails.put(host, n);
        // A host that fails for several channels in a row is not worth a probe
        // for every remaining channel in this run.
        if (n >= 8) deadHosts.add(host);
    }

    private java.util.List<String> fallbackHostsCached() {
        synchronized (this) {
            if (runHosts == null) {
                try {
                    runHosts = store.streamFallback()
                            ? store.fallbackHosts()
                            : java.util.Collections.<String>emptyList();
                } catch (Exception e) {
                    runHosts = java.util.Collections.emptyList();
                }
            }
            return runHosts;
        }
    }

    /** Answers that say "not now" or "not you", never that the channel is dead. */
    private static boolean inconclusive(String code) {
        try {
            int c = Integer.parseInt(code);
            return c == 401 || c == 403 || c == 407 || c == 408 || c == 423 || c == 425 || c == 429
                    || (c >= 450 && c < 500) || (c >= 500 && c < 600);
        } catch (Exception e) {
            return false;
        }
    }

    private static final java.util.Set<HttpURLConnection> OPEN = new java.util.HashSet<>();
    /** The run this worker belongs to; one that was stopped asks no more servers. */
    private static final ThreadLocal<Integer> RUN = new ThreadLocal<>();

    /** Waits while the viewer needs the account's only stream; false = the run is over. */
    private boolean mayAsk() {
        while (true) {
            synchronized (this) {
                Integer mine = RUN.get();
                if (mine == null || mine != generation) return false;
                if (paused || slots() > 0) return true;
            }
            try { Thread.sleep(1000); } catch (InterruptedException e) { return false; }
        }
    }

    /** The account or server is full, unlike 401 or 500 which are about one channel. */
    private static boolean crowded(String code) { return "429".equals(code) || "458".equals(code) || "503".equals(code); }

    private int goodRun;

    /** One URL with retries: a busy server is given time, a single timeout a second chance. */
    private Result probe(String url, int timeoutSec) {
        Result r = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            if (!mayAsk()) return result("unclear", 0, "0");
            r = probeOnce(url, timeoutSec);
            boolean busy = inconclusive(r.code), network = "timeout".equals(r.code) || "0".equals(r.code);
            if (!busy && !network) return r;
            synchronized (this) {
                if (crowded(r.code) && System.currentTimeMillis() >= busyUntil) {
                    // Too many streams at once: halve the pace, putResult() raises it again.
                    adaptive = Math.max(1, slots() / 2);
                    goodRun = 0;
                    busyUntil = System.currentTimeMillis() + 1000L * (attempt + 1);
                }
                if (network && (attempt == 1 || failStreak.size() >= FAILS_DOWN)) return r;
                if (!running || paused) return r;
            }
            try { Thread.sleep(700L * (attempt + 1)); } catch (InterruptedException e) { return r; }
        }
        return r;
    }

    /**
     * "Ping only" is the quick test the app had from the start: the first 64 kB with the time it took, so
     * empty and slow channels are found too. Playlists are not followed to the video.
     */
    private Result probeOnce(String url, int timeoutSec) {
        boolean quick = store.healthPing();
        long t0 = System.currentTimeMillis();
        try {
            // A playlist proves nothing by itself: follow it to the first media segment.
            boolean encrypted = false;
            for (int depth = 0; depth < 3; depth++) {
                Head h = head(url, timeoutSec, quick);
                long ms = System.currentTimeMillis() - t0;
                String code = String.valueOf(h.code);
                if (h.code < 200 || h.code >= 300) return result(inconclusive(code) ? "unclear" : "bad", ms, code);
                if (h.length == 0) return result("unclear", ms, "tom");
                String text = new String(h.data, 0, h.length, "UTF-8").trim();
                if (text.startsWith("\uFEFF")) text = text.substring(1).trim();
                boolean playlist = text.startsWith("#EXTM3U");
                if (quick || !playlist) {
                    // Panels answer 200 with an error page or a JSON message for dead channels.
                    boolean page = !playlist && (h.type.contains("text/html") || h.type.contains("json")
                            // The bytes of an encrypted segment are random.
                            || !encrypted && (text.startsWith("<") || text.startsWith("{")));
                    if (page && h.data[0] != 0x47) return result("bad", ms, Lang.t("no video"));
                    return result(ms < 1800 * (depth + 1) ? "ok" : "slow", ms, code);
                }
                Playlist list = new Playlist(text, h.length == h.data.length);
                if (list.next == null) {
                    return list.cut ? result("unclear", ms, "spellista") : result("bad", ms, Lang.t("empty playlist"));
                }
                encrypted = list.encrypted;
                String next = list.next;
                url = new URL(new URL(h.url), next).toString();
            }
            return result("unclear", System.currentTimeMillis() - t0, "spellista");
        } catch (SocketTimeoutException e) {
            return result("bad", System.currentTimeMillis() - t0, "timeout");
        } catch (IOException e) {
            return result("unclear", System.currentTimeMillis() - t0, "0");
        } catch (Exception e) {
            return result("bad", System.currentTimeMillis() - t0, "fel");
        }
    }

    private static final class Head {
        int code, length;
        String type = "", url;
        byte[] data;
    }

    /** The first kilobytes of a stream, enough to tell video from an error page. */
    private static Head head(String url, int timeoutSec, boolean quick) throws IOException {
        long deadline = System.currentTimeMillis() + timeoutSec * 1000L + 1500L;
        HttpURLConnection c = null;
        try {
            Head h = new Head();
            // Java never follows http -> https redirects by itself.
            for (int hop = 0; ; hop++) {
                c = Net.open(url);
                synchronized (OPEN) { OPEN.add(c); }
                c.setConnectTimeout(timeoutSec * 1000);
                c.setReadTimeout(timeoutSec * 1000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Accept", "*/*");
                if (quick) c.setRequestProperty("Range", "bytes=0-65535");
                h.code = c.getResponseCode();
                String to = h.code >= 301 && h.code <= 308 ? c.getHeaderField("Location") : null;
                if (to == null || hop >= 4) break;
                url = new URL(new URL(url), to).toString();
                synchronized (OPEN) { OPEN.remove(c); }
                c.disconnect();
            }
            h.url = c.getURL().toString();
            h.type = c.getContentType() == null ? "" : c.getContentType().toLowerCase(java.util.Locale.ROOT);
            if (h.code < 200 || h.code >= 300) return h;
            h.data = new byte[(quick ? 64 : 16) * 1024];
            InputStream in = c.getInputStream();
            int n;
            while (h.length < h.data.length && System.currentTimeMillis() < deadline
                    && (n = in.read(h.data, h.length, h.data.length - h.length)) > 0) h.length += n;
            return h;
        } finally {
            // Closes the socket at once, so the account's stream slot is free for the next channel.
            synchronized (OPEN) { OPEN.remove(c); }
            if (c != null) try { c.disconnect(); } catch (Exception ignored) {}
        }
    }

    /** First address in a playlist, of which only the beginning may have been read. */
    static final class Playlist {
        final String next;
        final boolean encrypted, cut;

        Playlist(String text, boolean cut) {
            String found = null;
            boolean key = false;
            String[] lines = text.split("\\r?\\n");
            // The last line of a cut sample may be half an address.
            for (int i = 0; i < lines.length - (cut ? 1 : 0) && found == null; i++) {
                String line = lines[i].trim();
                if (line.startsWith("#EXT-X-KEY:")) key = !line.contains("METHOD=NONE");
                else if (!line.isEmpty() && !line.startsWith("#")) found = line;
            }
            next = found;
            encrypted = key;
            this.cut = cut;
        }
    }

    private static Result result(String state, long ms, String code) {
        Result r = new Result();
        r.state = state;
        r.ms = ms;
        r.code = code;
        return r;
    }
}
