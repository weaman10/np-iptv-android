package com.npiptv.app.data;

import com.npiptv.app.Lang;

import android.util.JsonReader;
import android.util.JsonToken;
import android.util.JsonWriter;

import com.npiptv.app.App;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Xtream Codes client, written from scratch for NP IPTV. */
public final class XtreamSource implements Source {
    private final Models.Profile p;
    private final String base;
    private final Map<String, Object> cache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> cacheAt = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long TTL = 10 * 60 * 1000L;

    /** Live import progress for the UI ("Hämtar katalog… 34 000 kanaler"). */
    public static volatile int syncCount;
    public static volatile long syncStartedAt;
    private static final long DISK_TTL = 12 * 3600 * 1000L;
    private final java.io.File cacheDir;
    private final String cacheKey;

    /* Parsed once and reused. Avoids keeping both the JSON tree and the channel lists in memory. */
    private final Map<String, List<Models.Movie>> categoryMovies = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, List<Models.Series>> categorySeries = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, List<Models.Channel>> categoryLive = new java.util.concurrent.ConcurrentHashMap<>();

    public XtreamSource(Models.Profile profile) {
        this.p = profile;
        this.base = Util.normalizeServer(profile.server);
        java.io.File dir = new java.io.File(App.get().getCacheDir(), "xtream");
        if (!dir.exists()) dir.mkdirs();
        cacheDir = dir;
        cacheKey = cacheKeyFor(profile);
    }

    /** Stable key of a profile's catalogue rows and cache files. */
    public static String cacheKeyFor(Models.Profile profile) {
        // M3U profiles have no server/user: key them by playlist URL so two playlists
        // never share (and wipe) each other's catalogue rows.
        String h = profile.isXtream()
                ? Store.sha256(profile.server + "|" + profile.user + "|" + profile.kind)
                : Store.sha256("m3u|" + (profile.m3uUrl == null ? "" : profile.m3uUrl));
        return h.length() >= 12 ? h.substring(0, 12) : h;
    }

    /**
     * Deletes everything stored on disk for a profile (catalogue rows, FTS rows,
     * sync state and cached API files). Blocking: call from a worker thread.
     * Shared by clearCache() and Store.removeProfile().
     */
    public static void purgeStorage(Models.Profile profile) {
        if (profile == null) return;   // M3U playlists keep catalogue rows too
        String key = cacheKeyFor(profile);
        if (key.isEmpty()) return;
        // Skipped (not retried) while an import is running; "Rensa cache" cleans up later.
        try {
            if (!CatalogDb.get(App.get()).clearProfile(key)) return;
        } catch (Exception ignored) {}
        try {
            java.io.File dir = new java.io.File(App.get().getCacheDir(), "xtream");
            java.io.File[] files = dir.listFiles();
            if (files != null) for (java.io.File f : files) {
                if (f.getName().startsWith("xtream_" + key + "_")) f.delete();
            }
        } catch (Exception ignored) {}
        if (!profile.isXtream()) {
            // M3U: the playlist copy and its ETag file (same naming as M3uSource.cacheFile()).
            try {
                String name = "m3u_" + Store.sha256(profile.m3uUrl == null ? "" : profile.m3uUrl)
                        .substring(0, 16) + ".txt";
                java.io.File dir = new java.io.File(App.get().getCacheDir(), "m3u");
                new java.io.File(dir, name).delete();
                new java.io.File(dir, name + ".meta").delete();
            } catch (Exception ignored) {}
        }
    }

    @Override public Models.Profile profile() { return p; }

    private final java.util.concurrent.ExecutorService bg =
            worker();

    /** One thread that ends when idle: a new source is created at every profile switch. */
    private static java.util.concurrent.ExecutorService worker() {
        java.util.concurrent.ThreadPoolExecutor e = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
                java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<Runnable>());
        e.allowCoreThreadTimeOut(true);
        return e;
    }

    private final java.util.Set<String> refreshing = java.util.Collections.newSetFromMap(
            new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    /**
     * Serves the saved catalogue immediately and refreshes it afterwards, so a
     * 24 h old cache never makes the user stare at "Laddar…" for minutes.
     */
    private void refreshLater(final CatalogDb db, final String kind) {
        Long failedAt = importErrorAt.get(kind);
        if (failedAt != null && System.currentTimeMillis() - failedAt < IMPORT_RETRY_MS) return;
        if (!refreshing.add(kind)) return;
        bg.execute(new Runnable() {
            @Override public void run() {
                try {
                    if ("movies".equals(kind)) syncMovies(db);
                    else if ("series".equals(kind)) syncSeries(db);
                    else syncLive(db);
                } catch (Exception e) {
                    noteImport(db, kind, e);
                } finally {
                    refreshing.remove(kind);
                }
            }
        });
    }

    /** Last import problem per kind: "" = import ran but the catalogue is empty, else the error. */
    private final java.util.Map<String, String> importError =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Long> importErrorAt =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** A failed/empty import is not restarted by search within this window. */
    private static final long IMPORT_RETRY_MS = 60_000L;

    private void noteImport(CatalogDb db, String kind, Exception e) {
        String err = null;
        if (e != null) {
            err = e.getMessage() == null || e.getMessage().isEmpty()
                    ? e.getClass().getSimpleName() : e.getMessage();
        } else {
            try { if (db.count(cacheKey, kind) == 0) err = ""; } catch (Exception ignored) {}
        }
        if (err == null) {
            importError.remove(kind);
            importErrorAt.remove(kind);
        } else {
            importError.put(kind, err);
            importErrorAt.put(kind, System.currentTimeMillis());
        }
    }

    @Override public String catalogError(String kind) { return importError.get(kind); }

    private boolean repairTried[] = new boolean[2];

    /**
     * Older catalogues were imported before the category repair existed, or the
     * panel answered the global list without category_id. Fill the missing
     * categories in the background (no table wipe) so the group filter works.
     * Runs at most once per app session and kind.
     */
    private void maybeRepair(final CatalogDb db, final String kind) {
        final int slot = "movies".equals(kind) ? 0 : 1;
        if (repairTried[slot]) return;
        repairTried[slot] = true;
        if (db.countWithoutCategory(cacheKey, kind) == 0) return;
        if (!refreshing.add(kind)) return;
        bg.execute(new Runnable() {
            @Override public void run() {
                db.beginImport();
                try {
                    if ("movies".equals(kind)) importMoviesPerCategory(db, true);
                    else importSeriesPerCategory(db, true);
                } catch (Exception ignored) {
                } finally {
                    db.endImport();
                    refreshing.remove(kind);
                }
            }
        });
    }

    /** True when cached rows can be shown while the refresh runs. */
    private boolean servedStale(CatalogDb db, String kind) {
        return !db.isFresh(cacheKey, kind) && db.count(cacheKey, kind) > 0;
    }

    @Override public void prefetch(String kind) {
        CatalogDb db = CatalogDb.get(App.get());
        if (db.isFresh(cacheKey, kind)) return;
        if (servedStale(db, kind)) {
            // Saved rows exist: refresh quietly, the screen shows them at once.
            refreshLater(db, kind);
            return;
        }
        if (!refreshing.add(kind)) return;
        try {
            if ("movies".equals(kind)) syncMovies(db);
            else if ("series".equals(kind)) syncSeries(db);
            else syncLive(db);
            noteImport(db, kind, null);
        } catch (Exception e) {
            noteImport(db, kind, e);
        } finally {
            refreshing.remove(kind);
        }
    }

    /**
     * Search never waits for an import: the old version polled here until the
     * import queued on {@link #bg} had finished, which with an empty catalogue
     * (new profile) meant live, then movies, then series - minutes, or forever
     * when the import could not start - with the UI stuck on "Söker…". Now a
     * stale catalogue is searched as-is, and an empty one starts the import on
     * {@link #bg} (never the shared App pool), reports {@link SearchProgress#onCatalogLoading}
     * and lets the caller search what exists (nothing). False = nothing to search.
     */
    private boolean readyForSearch(CatalogDb db, String kind, SearchProgress p) {
        if (db.isFresh(cacheKey, kind)) return true;
        // A failed/empty import is not restarted by every search (or auto-retry): the
        // screen then shows "Import misslyckades"/"Tom katalog" instead of "laddas".
        Long failedAt = importErrorAt.get(kind);
        if (failedAt == null || System.currentTimeMillis() - failedAt > IMPORT_RETRY_MS) {
            refreshLater(db, kind);
        }
        boolean importing = refreshing.contains(kind);
        if (db.count(cacheKey, kind) > 0) {
            // A first import commits batches as they come: rows seen now are incomplete. A
            // refresh (one transaction) still shows the complete old catalogue.
            if (importing && !db.bulkOpen() && p != null) p.onCatalogLoading();
            return true;
        }
        // Empty: the screen asks catalogLoading()/catalogError() whether it is still
        // importing or the import failed / came back empty.
        if (p != null) p.onCatalogLoading();
        return false;
    }

    @Override public boolean catalogLoading(String kind) { return refreshing.contains(kind); }

    /** Waits for a warmup import that is already running instead of repeating it. */
    private void awaitWarmup(String kind) {
        if (!refreshing.contains(kind)) return;
        synchronized (this) { /* the import holds this monitor */ }
    }

    @Override public int liveCount() { return CatalogDb.get(App.get()).count(cacheKey, "live"); }

    @Override public int movieCount() { return CatalogDb.get(App.get()).count(cacheKey, "movies"); }

    @Override public int seriesCount() { return CatalogDb.get(App.get()).count(cacheKey, "series"); }
    @Override public String kind() { return "xtream"; }

    private String apiUrl(String action, String extra) {
        StringBuilder sb = new StringBuilder(base);
        sb.append("/player_api.php?username=").append(enc(p.user));
        sb.append("&password=").append(enc(p.pass));
        if (action != null && !action.isEmpty()) sb.append("&action=").append(enc(action));
        if (extra != null && !extra.isEmpty()) sb.append('&').append(extra);
        return sb.toString();
    }

    private String httpGet(String url) throws java.io.IOException { return httpGet(url, 25000); }

    private String httpGet(String url, final int timeoutMs) throws java.io.IOException {
        return App.get().store.viaHosts(url, new Store.Request<String>() {
            @Override public String at(String u) throws java.io.IOException { return Http.get(u, timeoutMs); }
        });
    }

    private InputStream httpStream(String url, final int timeoutMs) throws java.io.IOException {
        return App.get().store.viaHosts(url, new Store.Request<InputStream>() {
            @Override public InputStream at(String u) throws java.io.IOException { return Http.stream(u, timeoutMs); }
        });
    }

    @Override public boolean tidy() throws Exception { return CatalogDb.get(App.get()).tidy(cacheKey, liveCategories()); }

    @Override public int[] tidyStats() { return CatalogDb.get(App.get()).tidyStats(cacheKey); }

    @Override public String testHost(String host) {
        long t = System.currentTimeMillis();
        try {
            JSONObject o = new JSONObject(Http.get(Util.swapHost(apiUrl(null, null), host), 8000));
            JSONObject user = o.optJSONObject("user_info");
            if (user == null || "0".equals(user.optString("auth", "1"))) return Lang.t("answers, but does not accept the login");
            App.get().store.markHostGood(host);
            return Lang.t("works (") + (System.currentTimeMillis() - t) + " ms)";
        } catch (java.io.IOException e) {
            if (!HostPlan.down(e, 0) && e.getMessage() != null && e.getMessage().startsWith("HTTP ")) {
                return Lang.t("answers, but refuses (") + e.getMessage() + ")";
            }
            return Lang.t("does not answer");
        } catch (Exception e) {
            return Lang.t("answers, but not like an IPTV server");
        }
    }

    @Override public int maxConnections() throws Exception {
        org.json.JSONObject user = new org.json.JSONObject(httpGet(apiUrl(null, null), 10000))
                .optJSONObject("user_info");
        return user == null ? 0 : Math.max(0, user.optInt("max_connections", 0));
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (Exception e) { return s == null ? "" : s; }
    }

    private JSONArray array(String action) throws Exception {
        String memKey = "arr:" + action;
        Long at = cacheAt.get(memKey);
        if (at != null && System.currentTimeMillis() - at < TTL && cache.containsKey(memKey)) {
            return (JSONArray) cache.get(memKey);
        }
        JSONArray arr = loadDiskArray(action, null);
        cache.put(memKey, arr);
        cacheAt.put(memKey, System.currentTimeMillis());
        return arr;
    }

    private JSONArray loadDiskArray(String action, String suffix) throws Exception {
        java.io.File f = diskFile(action, suffix);
        boolean fresh = f.exists()
                && System.currentTimeMillis() - f.lastModified() < DISK_TTL;
        if (fresh) {
            try { return new JSONArray(readText(f)); } catch (Exception ignored) {}
        }
        try {
            String url = apiUrl(action, suffix != null && suffix.startsWith("category_id=") ? suffix : null);
            String text = httpGet(url);
            JSONArray arr = parseArray(text);
            writeText(f, text);
            return arr;
        } catch (Exception e) {
            if (f.exists()) {
                try { return new JSONArray(readText(f)); } catch (Exception ignored) {}
            }
            throw e;
        }
    }

    private JSONArray parseArray(String text) throws Exception {
        String trimmed = text.trim();
        if (trimmed.startsWith("{")) {
            JSONObject o = new JSONObject(trimmed);
            if (o.has("error")) throw new Exception(o.optString("error"));
            if (o.has("user_info")) throw new Exception(Lang.t("The server did not accept the login."));
            return o.optJSONArray("data") != null ? o.optJSONArray("data") : new JSONArray();
        }
        return new JSONArray(trimmed);
    }

    private java.io.File diskFile(String action, String suffix) {
        String name = "xtream_" + cacheKey + "_" + action
                + (suffix == null ? "" : "_" + Store.sha256(suffix).substring(0, 8)) + ".json";
        return new java.io.File(cacheDir, name);
    }

    private static String readText(java.io.File f) {
        try {
            byte[] data = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int off = 0, n;
            while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
            in.close();
            return new String(data, "UTF-8");
        } catch (Exception e) { return ""; }
    }

    private static void writeText(java.io.File f, String text) {
        try {
            java.io.File tmp = new java.io.File(f.getAbsolutePath() + ".tmp");
            java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
            out.write(text.getBytes("UTF-8"));
            out.close();
            if (f.exists() && !f.delete()) { /* overwrite below */ }
            if (!tmp.renameTo(f)) {
                java.io.FileOutputStream fallback = new java.io.FileOutputStream(f);
                fallback.write(text.getBytes("UTF-8"));
                fallback.close();
                tmp.delete();
            }
        } catch (Exception ignored) {}
    }

    @Override public List<Models.Category> liveCategories() throws Exception {
        return categories("get_live_categories");
    }

    @Override public List<Models.Category> movieCategories() throws Exception {
        return categories("get_vod_categories");
    }

    @Override public List<Models.Category> seriesCategories() throws Exception {
        return categories("get_series_categories");
    }

    /**
     * Category lists are tiny but every screen used to fetch them from the
     * network on open. They are cached for 24 h and refreshed quietly after an
     * hour, so Live-TV/Filmer/Serier open instantly and still pick up new groups.
     */
    private List<Models.Category> categories(final String action) throws Exception {
        final Store store = Store.get(App.get());
        final String key = cacheKey + ":" + action;
        final String raw = store.cacheGet(key);
        final long age = System.currentTimeMillis() - store.cacheAt(key);
        List<Models.Category> cached = parseCachedCategories(raw);
        if (!cached.isEmpty() && age < 24 * 3600 * 1000L) {
            if (age > 3600 * 1000L) {
                bg.execute(new Runnable() {
                    @Override public void run() {
                        try { store.cachePut(key, encodeCategories(fetchCategories(action))); }
                        catch (Exception ignored) {}
                    }
                });
            }
            return cached;
        }
        try {
            List<Models.Category> fresh = fetchCategories(action);
            store.cachePut(key, encodeCategories(fresh));
            return fresh;
        } catch (Exception e) {
            if (!cached.isEmpty()) return cached;
            throw e;
        }
    }

    private List<Models.Category> fetchCategories(String action) throws Exception {
        JSONArray arr = array(action);
        List<Models.Category> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            out.add(new Models.Category(o.optString("category_id"), o.optString("category_name")));
        }
        return out;
    }

    private static String encodeCategories(List<Models.Category> cats) {
        JSONArray arr = new JSONArray();
        try {
            for (Models.Category cat : cats) {
                JSONArray one = new JSONArray();
                one.put(cat.id);
                one.put(cat.name);
                arr.put(one);
            }
        } catch (Exception ignored) {}
        return arr.toString();
    }

    private static List<Models.Category> parseCachedCategories(String raw) {
        List<Models.Category> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONArray one = arr.optJSONArray(i);
                if (one == null || one.length() < 2) continue;
                out.add(new Models.Category(one.optString(0), one.optString(1)));
            }
        } catch (Exception ignored) {}
        return out;
    }

    @Override public List<Models.Channel> live(String categoryId) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (servedStale(db, "live")) refreshLater(db, "live");
        else if (!db.isFresh(cacheKey, "live")) syncLive(db);
        return db.live(cacheKey, categoryId);
    }

    @Override public List<Models.Channel> liveForCategory(String categoryId) throws Exception {
        return live(categoryId);
    }

    @Override public List<Models.Channel> livePage(String categoryId, int limit, int offset) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (servedStale(db, "live")) refreshLater(db, "live");
        else if (!db.isFresh(cacheKey, "live")) syncLive(db);
        return db.livePage(cacheKey, categoryId, limit, offset);
    }

    @Override public List<Models.Channel> livePageIn(List<String> categories,
                                                     List<String> excluded,
                                                     int limit, int offset) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (servedStale(db, "live")) refreshLater(db, "live");
        else if (!db.isFresh(cacheKey, "live")) syncLive(db);
        return db.livePageIn(cacheKey, categories, excluded, limit, offset);
    }

    @Override public List<Models.Channel> livePageAfter(List<String> categories,
                                                        List<String> excluded,
                                                        long afterRowid, int limit) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (servedStale(db, "live")) refreshLater(db, "live");
        else if (!db.isFresh(cacheKey, "live")) syncLive(db);
        return db.livePageAfter(cacheKey, categories, excluded, afterRowid, limit);
    }

    @Override public Models.Channel liveNeighbor(String categoryId, String channelId,
                                                 int direction) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        Models.Channel ch = db.liveNeighbor(cacheKey, categoryId, channelId, direction);
        // Called on a worker thread only. While a refresh runs (reads see the old
        // snapshot because the refresh is one transaction) a miss may be transient:
        // retry for at most ~2 s before giving up.
        long deadline = System.currentTimeMillis() + 2000;
        while (ch == null && refreshing.contains("live")
                && System.currentTimeMillis() < deadline) {
            try { Thread.sleep(150); } catch (InterruptedException ie) { break; }
            ch = db.liveNeighbor(cacheKey, categoryId, channelId, direction);
        }
        if (ch == null && !servedStale(db, "live") && !db.isFresh(cacheKey, "live")) {
            syncLive(db);   // channel started from Hem before the list was fetched
            ch = db.liveNeighbor(cacheKey, categoryId, channelId, direction);
        }
        return ch;
    }

    @Override public void scanLive(ChannelVisitor visitor) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (servedStale(db, "live")) refreshLater(db, "live");
        else if (!db.isFresh(cacheKey, "live")) syncLive(db);
        db.scanLive(cacheKey, visitor);
    }

    @Override public void eachLive(EachChannel visitor) throws Exception { eachLive(null, visitor); }

    @Override public void eachLive(List<String> categories, EachChannel visitor) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (servedStale(db, "live")) refreshLater(db, "live");
        else if (!db.isFresh(cacheKey, "live")) syncLive(db);
        db.eachLive(cacheKey, categories, visitor);
    }

    private synchronized void syncLive(CatalogDb db) throws Exception {
        if (db.isFresh(cacheKey, "live")) return;   // another screen fetched it while this one waited
        syncCount = 0;
        syncStartedAt = System.currentTimeMillis();
        CatalogProgress.start("live");
        try {
            // One transaction: readers (UI paging, zapping) see the old rows until
            // the import has fully committed; a failed import rolls back.
            db.beginBulk();
            try {
                db.clear(cacheKey, "live");
                InputStream in = httpStream(apiUrl("get_live_streams", null), 30000);
                importChannels(in, db);
                // An empty answer must not replace the saved list.
                if (db.count(cacheKey, "live") == 0) throw new java.io.IOException(Lang.t("The server sent no channels."));
                try { tidy(); } catch (Exception e) { App.logError("tidy", e); }   // the list works without it
                db.applyMoves(cacheKey, App.get().store.channelMoves(p));
                db.mark(cacheKey, "live");
                db.commitBulk();
            } finally {
                db.endBulk();
            }
            App.get().store.touchHidden();   // Live-TV reads the new list when it is shown next
            db.finishImport();
            noteImport(db, "live", null);
        } catch (Exception e) {
            noteImport(db, "live", e);
            if (db.count(cacheKey, "live") == 0) throw e;
        } finally {
            done("live");
        }
    }

    /** Stores the run's size/time so the next import can show "ca X s kvar". */
    private void done(String kind) {
        long ms = System.currentTimeMillis() - CatalogProgress.startedAt;
        CatalogProgress.finish();
        try {
            int rows = CatalogDb.get(App.get()).count(cacheKey, kind);
            if (rows > 0) Store.get(App.get()).setCatalogStats(kind, rows, ms);
        } catch (Exception ignored) {}
    }

    private void importChannels(InputStream in, CatalogDb db) throws Exception {
        JsonReader r = new JsonReader(new InputStreamReader(in, "UTF-8"));
        List<Models.Channel> batch = new ArrayList<>(2100);
        try {
            beginList(r);
            while (r.hasNext()) {
                r.beginObject();
                Models.Channel c = new Models.Channel();
                while (r.hasNext()) {
                    String n = r.nextName();
                    if ("stream_id".equals(n)) c.id = readString(r);
                    else if ("name".equals(n)) c.name = readString(r).trim();
                    else if ("stream_icon".equals(n)) c.logo = readString(r);
                    else if ("epg_channel_id".equals(n)) c.epgId = readString(r);
                    else if ("num".equals(n)) c.num = readString(r);
                    else if ("tv_archive".equals(n)) c.archive = readInt(r) == 1;
                    else if ("category_id".equals(n)) c.group = readString(r);
                    else r.skipValue();
                }
                r.endObject();
                if (c.id != null && !c.id.isEmpty()) batch.add(c);
                if (batch.size() >= 2000) {
                    db.insertChannels(cacheKey, batch);
                    syncCount += batch.size();
                    CatalogProgress.step(syncCount);
                    batch.clear();
                }
            }
            r.endArray();
        } finally {
            try { r.close(); } catch (Exception ignored) {}
        }
        if (!batch.isEmpty()) db.insertChannels(cacheKey, batch);
    }

    @Override public List<Models.Movie> movies(String categoryId) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("movies");
        if (servedStale(db, "movies")) refreshLater(db, "movies");
        else if (!db.isFresh(cacheKey, "movies")) syncMovies(db);
        return db.movies(cacheKey, categoryId);
    }

    @Override public List<Models.Movie> moviesPageIn(List<String> categories,
                                                     int limit, int offset) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("movies");
        maybeRepair(db, "movies");
        if (servedStale(db, "movies")) refreshLater(db, "movies");
        else if (!db.isFresh(cacheKey, "movies")) syncMovies(db);
        return db.moviesPageIn(cacheKey, categories, limit, offset);
    }

    @Override public List<Models.Movie> moviesSorted(List<String> categories, int sort,
                                                  int limit, int offset) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("movies");
        maybeRepair(db, "movies");
        if (servedStale(db, "movies")) refreshLater(db, "movies");
        else if (!db.isFresh(cacheKey, "movies")) syncMovies(db);
        return db.moviesSorted(cacheKey, categories, sort, limit, offset);
    }

    @Override public List<Models.Movie> moviesPageAfter(List<String> categories,
                                                        long afterRowid, int limit) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("movies");
        maybeRepair(db, "movies");
        if (servedStale(db, "movies")) refreshLater(db, "movies");
        else if (!db.isFresh(cacheKey, "movies")) syncMovies(db);
        return db.moviesPageAfter(cacheKey, categories, afterRowid, limit);
    }

    @Override public List<Models.Movie> moviesPage(String categoryId, int limit, int offset) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("movies");
        maybeRepair(db, "movies");
        if (servedStale(db, "movies")) refreshLater(db, "movies");
        else if (!db.isFresh(cacheKey, "movies")) syncMovies(db);
        return db.moviesPage(cacheKey, categoryId, limit, offset);
    }

    /** Some servers answer an error object ("{...}") with status 200. */
    private static void beginList(JsonReader r) throws Exception {
        if (r.peek() != JsonToken.BEGIN_ARRAY) throw new java.io.IOException(Lang.t("The server sent no list"));
        r.beginArray();
    }

    private static String readString(JsonReader r) throws Exception {
        JsonToken t = r.peek();
        if (t == JsonToken.NULL) { r.nextNull(); return ""; }
        if (t == JsonToken.BOOLEAN) return String.valueOf(r.nextBoolean());
        return r.nextString();
    }

    private static int readInt(JsonReader r) throws Exception {
        JsonToken t = r.peek();
        if (t == JsonToken.NULL) { r.nextNull(); return 0; }
        if (t == JsonToken.NUMBER) return (int) r.nextDouble();
        if (t == JsonToken.STRING) return Util.parseInt(r.nextString(), 0);
        if (t == JsonToken.BOOLEAN) return r.nextBoolean() ? 1 : 0;
        r.skipValue();
        return 0;
    }

    private synchronized void syncMovies(CatalogDb db) throws Exception {
        if (db.isFresh(cacheKey, "movies")) return;   // another screen fetched it while this one waited
        CatalogProgress.start("movies");
        db.beginImport();
        try {
            // A refresh is one transaction: readers keep the old list until commit and a failed
            // import rolls back. A first import commits as it goes, so rows appear at once.
            boolean refresh = db.count(cacheKey, "movies") > 0;
            if (refresh) db.beginBulk();
            try {
            db.clear(cacheKey, "movies");
            InputStream in = httpStream(apiUrl("get_vod_streams", null), 30000);
            importMovies(in, db);
            if (db.count(cacheKey, "movies") == 0) importMoviesPerCategory(db, false);
            else if (db.countWithoutCategory(cacheKey, "movies") > 0) {
                importMoviesPerCategory(db, true);
            }
            if (db.count(cacheKey, "movies") > 0) {
                db.mark(cacheKey, "movies");
                if (refresh) db.commitBulk();
            }
            } finally {
                if (refresh) db.endBulk();
            }
            db.finishImport();
            noteImport(db, "movies", null);
        } catch (Exception e) {
            noteImport(db, "movies", e);
            if (db.count(cacheKey, "movies") == 0) throw e;
        } finally {
            db.endImport();
            done("movies");
        }
    }

    /**
     * Some panels answer an empty list for get_vod_streams unless a category is
     * supplied. Try each category before declaring the account empty.
     */
    private void importMoviesPerCategory(CatalogDb db, boolean forceCategory) {
        List<Models.Category> cats;
        try { cats = categories("get_vod_categories"); } catch (Exception e) { return; }
        int tried = 0;
        long deadline = System.currentTimeMillis() + 90 * 1000L;
        for (Models.Category cat : cats) {
            if (cat == null || cat.id == null || cat.id.isEmpty()) continue;
            if (tried++ >= 80 || System.currentTimeMillis() > deadline) break;
            try {
                InputStream in = httpStream(
                        apiUrl("get_vod_streams", "category_id=" + enc(cat.id)), 15000);
                importMovies(in, db, forceCategory ? cat.id : null);
            } catch (Exception ignored) {}
        }
    }

    /** Panels name the release date differently, and some send only the year. */
    private static boolean isDate(String n) {
        return "release_date".equals(n) || "releaseDate".equals(n) || "releasedate".equals(n) || "year".equals(n);
    }

    private static String longer(String a, String b) { return b != null && b.length() > a.length() ? b : a; }

    private void importMovies(InputStream in, CatalogDb db) throws Exception {
        importMovies(in, db, null);
    }

    private void importMovies(InputStream in, CatalogDb db, String forcedCategory) throws Exception {
        JsonReader r = new JsonReader(new InputStreamReader(in, "UTF-8"));
        List<Models.Movie> batch = new ArrayList<>(550);
        int imported = 0;
        try {
            beginList(r);
            while (r.hasNext()) {
                r.beginObject();
                Models.Movie m = new Models.Movie();
                while (r.hasNext()) {
                    String n = r.nextName();
                    if ("stream_id".equals(n)) m.id = readString(r);
                    else if ("name".equals(n)) m.name = Util.cleanName(readString(r));
                    else if ("stream_icon".equals(n)) m.poster = readString(r);
                    else if ("container_extension".equals(n)) m.ext = readString(r);
                    else if ("rating".equals(n)) m.rating = readString(r);
                    else if (isDate(n)) m.released = longer(m.released, readString(r));
                    else if ("category_id".equals(n)) m.group = readString(r);
                    else r.skipValue();
                }
                r.endObject();
                if (forcedCategory != null && (m.group == null || m.group.isEmpty())) {
                    m.group = forcedCategory;
                }
                if (m.id != null && !m.id.isEmpty()) batch.add(m);
                if (batch.size() >= 2000) {
                    db.insertMovies(cacheKey, batch);
                    imported += batch.size();
                    CatalogProgress.step(imported);
                    batch.clear();
                }
            }
            r.endArray();
        } finally {
            try { r.close(); } catch (Exception ignored) {}
        }
        if (!batch.isEmpty()) db.insertMovies(cacheKey, batch);
    }

    @Override public List<Models.Series> seriesList(String categoryId) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("series");
        if (servedStale(db, "series")) refreshLater(db, "series");
        else if (!db.isFresh(cacheKey, "series")) syncSeries(db);
        return db.series(cacheKey, categoryId);
    }

    @Override public List<Models.Series> seriesPageIn(List<String> categories,
                                                      int limit, int offset) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("series");
        maybeRepair(db, "series");
        if (servedStale(db, "series")) refreshLater(db, "series");
        else if (!db.isFresh(cacheKey, "series")) syncSeries(db);
        return db.seriesPageIn(cacheKey, categories, limit, offset);
    }

    @Override public List<Models.Series> seriesSorted(List<String> categories, int sort,
                                                  int limit, int offset) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("series");
        maybeRepair(db, "series");
        if (servedStale(db, "series")) refreshLater(db, "series");
        else if (!db.isFresh(cacheKey, "series")) syncSeries(db);
        return db.seriesSorted(cacheKey, categories, sort, limit, offset);
    }

    @Override public List<Models.Series> seriesPageAfter(List<String> categories,
                                                         long afterRowid, int limit) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("series");
        maybeRepair(db, "series");
        if (servedStale(db, "series")) refreshLater(db, "series");
        else if (!db.isFresh(cacheKey, "series")) syncSeries(db);
        return db.seriesPageAfter(cacheKey, categories, afterRowid, limit);
    }

    @Override public List<Models.Series> seriesPage(String categoryId, int limit, int offset) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("series");
        maybeRepair(db, "series");
        if (servedStale(db, "series")) refreshLater(db, "series");
        else if (!db.isFresh(cacheKey, "series")) syncSeries(db);
        return db.seriesPage(cacheKey, categoryId, limit, offset);
    }

    @Override public boolean moveLive(Store.Move move) {
        // Saved first: an import that ends in between then has it too, and doing it twice changes nothing.
        App.get().store.addChannelMove(p, move);
        return CatalogDb.get(App.get()).moveLive(cacheKey, move.groups, move.id, move.anchor, move.after);
    }

    @Override public List<Models.Channel> liveByIds(List<String> ids) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (servedStale(db, "live")) refreshLater(db, "live");
        else if (!db.isFresh(cacheKey, "live")) syncLive(db);
        return db.liveByIds(cacheKey, ids);
    }

    @Override public List<Models.Movie> moviesByIds(List<String> ids) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("movies");
        if (servedStale(db, "movies")) refreshLater(db, "movies");
        else if (!db.isFresh(cacheKey, "movies")) syncMovies(db);
        return db.moviesByIds(cacheKey, ids);
    }

    @Override public List<Models.Series> seriesByIds(List<String> ids) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        awaitWarmup("series");
        if (servedStale(db, "series")) refreshLater(db, "series");
        else if (!db.isFresh(cacheKey, "series")) syncSeries(db);
        return db.seriesByIds(cacheKey, ids);
    }

    @Override public Models.Channel channelById(String id) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (servedStale(db, "live")) refreshLater(db, "live");
        else if (!db.isFresh(cacheKey, "live")) syncLive(db);
        return db.liveById(cacheKey, id);
    }

    @Override public List<Models.Channel> searchLive(String q, int limit, java.util.Collection<String> cats,
                                                SearchProgress p) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (p == null && db.count(cacheKey, "live") == 0) syncLive(db);
        else if (!readyForSearch(db, "live", p)) return new ArrayList<>();
        return db.searchLive(cacheKey, q, limit, cats, p);
    }

    @Override public List<Models.Movie> searchMovies(String q, int limit, java.util.Collection<String> cats,
                                                SearchProgress p) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (p == null && db.count(cacheKey, "movies") == 0) syncMovies(db);
        else if (!readyForSearch(db, "movies", p)) return new ArrayList<>();
        return db.searchMovies(cacheKey, q, limit, cats, p);
    }

    @Override public List<Models.Series> searchSeries(String q, int limit, java.util.Collection<String> cats,
                                                SearchProgress p) throws Exception {
        CatalogDb db = CatalogDb.get(App.get());
        if (p == null && db.count(cacheKey, "series") == 0) syncSeries(db);
        else if (!readyForSearch(db, "series", p)) return new ArrayList<>();
        return db.searchSeries(cacheKey, q, limit, cats, p);
    }

    @Override public Models.Movie movieInfo(String id) throws Exception {
        if (id == null || id.isEmpty()) return null;
        JSONObject o = new JSONObject(httpGet(apiUrl("get_vod_info", "vod_id=" + enc(id))));
        if (o.optInt("info", 1) == 0 && o.optJSONObject("info") == null) return null;
        Models.Movie m = new Models.Movie();
        m.id = id;
        JSONObject info = o.optJSONObject("info");
        JSONObject data = o.optJSONObject("movie_data");
        if (data != null) {
            m.name = Util.cleanName(data.optString("name", ""));
            m.poster = data.optString("stream_icon", "");
            String ext = data.optString("container_extension", "");
            if (!ext.isEmpty()) m.ext = ext;
            if (m.group.isEmpty()) m.group = data.optString("category_id", "");
        }
        if (info != null) fillInfo(m, info);
        return m;
    }

    @Override public Models.Series seriesInfo(String id) throws Exception {
        if (id == null || id.isEmpty()) return null;
        JSONObject o = new JSONObject(httpGet(apiUrl("get_series_info", "series_id=" + enc(id))));
        Models.Series ser = new Models.Series();
        ser.id = id;
        JSONObject info = o.optJSONObject("info");
        if (info != null) {
            ser.name = Util.cleanName(info.optString("name", ""));
            ser.poster = info.optString("cover", info.optString("movie_image", ""));
            ser.plot = info.optString("plot", "");
            ser.rating = info.optString("rating", "");
            ser.cast = info.optString("cast", "");
            ser.director = info.optString("director", "");
            ser.genre = info.optString("genre", "");
            ser.released = info.optString("releaseDate", info.optString("releasedate", ""));
            ser.backdrop = backdropOf(info);
            ser.trailer = trailerOf(info);
        }
        return ser;
    }

    private static void fillInfo(Models.Movie m, JSONObject info) {
        if (m.name == null || m.name.isEmpty()) m.name = Util.cleanName(info.optString("name", ""));
        if (m.poster == null || m.poster.isEmpty()) {
            m.poster = info.optString("movie_image", "");
        }
        if (m.plot == null || m.plot.isEmpty()) m.plot = info.optString("plot", "");
        if (m.rating == null || m.rating.isEmpty()) m.rating = info.optString("rating", "");
        m.cast = info.optString("cast", info.optString("actors", ""));
        m.director = info.optString("director", "");
        m.genre = info.optString("genre", "");
        m.duration = info.optString("duration", "");
        m.released = info.optString("releasedate", info.optString("releaseDate", ""));
        m.backdrop = backdropOf(info);
        m.trailer = trailerOf(info);
    }

    /** youtube_trailer, else trailer, else youtube; trimmed, empty when missing or "null". */
    private static String trailerOf(JSONObject info) {
        String[] keys = {"youtube_trailer", "trailer", "youtube"};
        for (String k : keys) {
            if (info.isNull(k)) continue;
            String v = info.optString(k, "").trim();
            if (!v.isEmpty() && !"null".equalsIgnoreCase(v)) return v;
        }
        return "";
    }

    /** backdrop_path is either a URL or an array of URLs depending on the panel. */
    private static String backdropOf(JSONObject info) {
        try {
            Object o = info.opt("backdrop_path");
            if (o instanceof JSONArray) {
                JSONArray a = (JSONArray) o;
                if (a.length() > 0) {
                    String url = a.optString(0, "");
                    if (!url.isEmpty()) return url;
                }
            } else if (o instanceof String) {
                String url = (String) o;
                if (url != null && !url.startsWith("[")) return url;
            }
        } catch (Exception ignored) {}
        return "";
    }

    private synchronized void syncSeries(CatalogDb db) throws Exception {
        if (db.isFresh(cacheKey, "series")) return;   // another screen fetched it while this one waited
        CatalogProgress.start("series");
        db.beginImport();
        try {
            // A refresh is one transaction: readers keep the old list until commit and a failed
            // import rolls back. A first import commits as it goes, so rows appear at once.
            boolean refresh = db.count(cacheKey, "series") > 0;
            if (refresh) db.beginBulk();
            try {
            db.clear(cacheKey, "series");
            InputStream in = httpStream(apiUrl("get_series", null), 30000);
            importSeries(in, db);
            if (db.count(cacheKey, "series") == 0) importSeriesPerCategory(db, false);
            else if (db.countWithoutCategory(cacheKey, "series") > 0) {
                // The global list came back without category_id: ask per category
                // so groups (and the group filter) actually work.
                importSeriesPerCategory(db, true);
            }
            if (db.count(cacheKey, "series") > 0) {
                db.mark(cacheKey, "series");
                if (refresh) db.commitBulk();
            }
            } finally {
                if (refresh) db.endBulk();
            }
            db.finishImport();
            noteImport(db, "series", null);
        } catch (Exception e) {
            noteImport(db, "series", e);
            if (db.count(cacheKey, "series") == 0) throw e;
        } finally {
            db.endImport();
            done("series");
        }
    }

    private void importSeriesPerCategory(CatalogDb db, boolean forceCategory) {
        List<Models.Category> cats;
        try { cats = categories("get_series_categories"); } catch (Exception e) { return; }
        int tried = 0;
        long deadline = System.currentTimeMillis() + 90 * 1000L;
        for (Models.Category cat : cats) {
            if (cat == null || cat.id == null || cat.id.isEmpty()) continue;
            if (tried++ >= 80 || System.currentTimeMillis() > deadline) break;
            try {
                InputStream in = httpStream(
                        apiUrl("get_series", "category_id=" + enc(cat.id)), 15000);
                importSeries(in, db, forceCategory ? cat.id : null);
            } catch (Exception ignored) {}
        }
    }

    private void importSeries(InputStream in, CatalogDb db) throws Exception {
        importSeries(in, db, null);
    }

    private void importSeries(InputStream in, CatalogDb db, String forcedCategory) throws Exception {
        JsonReader r = new JsonReader(new InputStreamReader(in, "UTF-8"));
        List<Models.Series> batch = new ArrayList<>(550);
        int imported = 0;
        try {
            beginList(r);
            while (r.hasNext()) {
                r.beginObject();
                Models.Series ser = new Models.Series();
                while (r.hasNext()) {
                    String n = r.nextName();
                    if ("series_id".equals(n)) ser.id = readString(r);
                    else if ("name".equals(n)) ser.name = Util.cleanName(readString(r));
                    else if ("cover".equals(n)) ser.poster = readString(r);
                    else if ("plot".equals(n)) ser.plot = readString(r);
                    else if ("rating".equals(n)) ser.rating = readString(r);
                    else if (isDate(n)) ser.released = longer(ser.released, readString(r));
                    else if ("category_id".equals(n)) ser.group = readString(r);
                    else r.skipValue();
                }
                r.endObject();
                if (forcedCategory != null && (ser.group == null || ser.group.isEmpty())) {
                    ser.group = forcedCategory;
                }
                if (ser.id != null && !ser.id.isEmpty()) batch.add(ser);
                if (batch.size() >= 2000) {
                    db.insertSeries(cacheKey, batch);
                    imported += batch.size();
                    CatalogProgress.step(imported);
                    batch.clear();
                }
            }
            r.endArray();
        } finally {
            try { r.close(); } catch (Exception ignored) {}
        }
        if (!batch.isEmpty()) db.insertSeries(cacheKey, batch);
    }
    @Override public List<Models.Season> seasons(String seriesId) throws Exception {
        String url = apiUrl("get_series_info", "series_id=" + enc(seriesId));
        JSONObject o = new JSONObject(httpGet(url));
        JSONObject eps = o.optJSONObject("episodes");
        List<Models.Season> seasons = new ArrayList<>();
        JSONArray list = o.optJSONArray("episodes");
        if (list != null) {   // some panels send a list of seasons instead of numbered ones
            eps = new JSONObject();
            for (int i = 0; i < list.length(); i++) {
                JSONArray one = list.optJSONArray(i);
                JSONObject first = one == null ? null : one.optJSONObject(0);
                if (first != null) eps.put(String.valueOf(first.optInt("season", i + 1)), one);
            }
        }
        if (eps == null) return seasons;

        JSONArray names = eps.names();
        if (names == null) return seasons;
        for (int s = 0; s < names.length(); s++) {
            String seasonKey = names.optString(s);
            JSONArray arr = eps.optJSONArray(seasonKey);
            if (arr == null) continue;
            Models.Season season = new Models.Season();
            season.number = Util.parseInt(seasonKey, s + 1);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                Models.Episode ep = new Models.Episode();
                ep.id = e.optString("id");
                ep.title = Util.cleanName(e.optString("title"));
                ep.ext = e.optString("container_extension", "mp4");
                ep.season = e.optInt("season", season.number);
                ep.episode = e.optInt("episode_num", i + 1);
                JSONObject info = e.optJSONObject("info");
                if (info != null) {
                    ep.plot = info.optString("plot", "");
                    if (ep.poster.isEmpty()) ep.poster = info.optString("movie_image", "");
                }
                season.episodes.add(ep);
            }
            seasons.add(season);
        }
        java.util.Collections.sort(seasons, new java.util.Comparator<Models.Season>() {
            @Override public int compare(Models.Season a, Models.Season b) {
                return Integer.compare(a.number, b.number);
            }
        });
        return seasons;
    }

    @Override public List<Models.Program> shortEpg(String streamId, int limit) throws Exception {
        String url = apiUrl("get_short_epg", "stream_id=" + enc(streamId) + "&limit=" + limit);
        JSONObject o = new JSONObject(httpGet(url));
        JSONArray arr = o.optJSONArray("epg_listings");
        List<Models.Program> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null) continue;
            Models.Program prog = new Models.Program();
            long start = e.optLong("start_timestamp", 0);
            long stop = e.optLong("stop_timestamp", 0);
            if (start <= 0) start = Util.parseXmltvTime(e.optString("start"));
            if (stop <= 0) stop = Util.parseXmltvTime(e.optString("stop"));
            if (start > 0 && start < 100000000000L) start *= 1000;
            if (stop > 0 && stop < 100000000000L) stop *= 1000;
            prog.start = start;
            prog.end = stop;
            prog.title = Util.b64(e.optString("title"));
            prog.desc = Util.b64(e.optString("description"));
            out.add(prog);
        }
        java.util.Collections.sort(out, new java.util.Comparator<Models.Program>() {
            @Override public int compare(Models.Program a, Models.Program b) {
                return Long.compare(a.start, b.start);
            }
        });
        return out;
    }

    @Override public String liveUrl(Models.Channel ch) {
        return base + "/live/" + enc(p.user) + "/" + enc(p.pass) + "/" + ch.id + ".m3u8";
    }

    @Override public String liveUrlAlt(Models.Channel ch) {
        return base + "/live/" + enc(p.user) + "/" + enc(p.pass) + "/" + ch.id + ".ts";
    }

    @Override public String movieUrl(Models.Movie m) {
        return base + "/movie/" + enc(p.user) + "/" + enc(p.pass) + "/" + m.id + "." + (m.ext == null || m.ext.isEmpty() ? "mp4" : m.ext);
    }

    @Override public String episodeUrl(Models.Episode ep) {
        return base + "/series/" + enc(p.user) + "/" + enc(p.pass) + "/" + ep.id + "." + (ep.ext == null || ep.ext.isEmpty() ? "mp4" : ep.ext);
    }

    /** Server clock minus UTC in ms: archive addresses carry the server's local time. */
    private volatile Long serverOffset;

    private String archiveStamp(long start) {
        if (serverOffset == null) {
            try {
                JSONObject info = new JSONObject(httpGet(apiUrl(null, null), 10000)).optJSONObject("server_info");
                if (info != null) serverOffset = Util.serverOffset(info.optString("time_now"), info.optLong("timestamp_now"));
            } catch (Exception ignored) {}
        }
        Long off = serverOffset;
        return Util.archiveStamp(start, off != null ? off : java.util.TimeZone.getDefault().getOffset(start));
    }

    @Override public List<Models.Program> archive(String channelId) throws Exception {
        JSONArray arr = new JSONObject(httpGet(apiUrl("get_simple_data_table", "stream_id=" + enc(channelId))))
                .optJSONArray("epg_listings");
        List<Models.Program> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (int i = 0; arr != null && i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null || e.optInt("has_archive") != 1 && e.optInt("now_playing") != 1) continue;
            Models.Program p = new Models.Program();
            p.start = e.optLong("start_timestamp") * 1000;
            p.end = e.optLong("stop_timestamp") * 1000;
            if (p.start <= 0 || p.end <= p.start || p.start > now) continue;
            Long off = Util.serverOffset(e.optString("start"), p.start / 1000);
            if (off != null) serverOffset = off;
            p.title = Util.b64(e.optString("title"));
            out.add(p);
        }
        java.util.Collections.sort(out, new java.util.Comparator<Models.Program>() {
            @Override public int compare(Models.Program a, Models.Program b) { return Long.compare(a.start, b.start); }
        });
        return out;
    }

    @Override public String archiveUrl(String channelId, long start, int minutes) {
        return base + "/timeshift/" + enc(p.user) + "/" + enc(p.pass) + "/" + minutes + "/" + archiveStamp(start)
                + "/" + channelId + ".ts";
    }

    @Override public String archiveUrlAlt(String channelId, long start, int minutes) {
        return base + "/streaming/timeshift.php?username=" + enc(p.user) + "&password=" + enc(p.pass)
                + "&stream=" + channelId + "&start=" + archiveStamp(start) + "&duration=" + minutes;
    }

    @Override public String epgUrl() {
        if (p.epgUrl != null && !p.epgUrl.isEmpty()) return p.epgUrl;
        return base + "/xmltv.php?username=" + enc(p.user) + "&password=" + enc(p.pass);
    }

    @Override public void clearCache() {
        cache.clear();
        cacheAt.clear();
        categoryLive.clear();
        purgeStorage(p);
    }
}
