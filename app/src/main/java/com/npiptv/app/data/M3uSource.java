package com.npiptv.app.data;

import com.npiptv.app.Lang;

import com.npiptv.app.App;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** M3U / M3U8 playlist backend, parsed locally. */
public final class M3uSource implements Source {
    private final Models.Profile p;
    private volatile boolean loaded;
    private volatile String error;
    /** A failed load is retried after a few seconds, not remembered until the app restarts. */
    private volatile long errorAt;
    /** True while ensureLoaded() fetches/parses the playlist (search does not wait for it). */
    private volatile boolean loading;
    /** Bumped by clearCache(); a load/import that started earlier must not mark itself ready. */
    private final java.util.concurrent.atomic.AtomicInteger generation =
            new java.util.concurrent.atomic.AtomicInteger();
    /** Generation captured by the running ensureLoaded(); read by writeDb(). */
    private int loadGen;
    /** Hash of the parsed playlist lines; stored in sync_state to skip identical re-imports. */
    private long parsedSig;
    private static final String SIG_TYPE = "m3u_sig";
    private static final long PARSER_VERSION = 4;
    /** One monitor per catalogue key: instances of the same profile never import at once. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> WRITE_LOCKS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static Object lockFor(String key) {
        Object lock = WRITE_LOCKS.get(key);
        if (lock == null) {
            Object fresh = new Object();
            lock = WRITE_LOCKS.putIfAbsent(key, fresh);
            if (lock == null) lock = fresh;
        }
        return lock;
    }
    /** Catalogue rows in CatalogDb share the Xtream key scheme (server|user|kind). */
    private final String cacheKey;
    /** True once the parsed playlist has been written to CatalogDb; else memory lists are used. */
    private volatile boolean dbReady;
    /* Per kind: false when the playlist has duplicate ids (DB would collapse them). */
    private volatile boolean liveInDb, moviesInDb, seriesInDb;
    /** Row counts written by the last successful import; dbFor() checks the DB against these. */
    private volatile int liveRows, movieRows, seriesRows;
    /** True once the big lists were dropped because CatalogDb serves every kind. */
    private volatile boolean memoryReleased;
    /** One reload from the cache file after a release; reset by clearCache(). */
    private volatile boolean reloadTried;
    /** Series whose episodes collide on (season, episode); served from memory. */
    private final java.util.Set<String> episodesInMemory =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private final List<Models.Channel> channels = new ArrayList<>();
    private final List<Models.Movie> movies = new ArrayList<>();
    private final Map<String, Models.Series> series = new LinkedHashMap<>();
    private final Map<String, List<Models.Episode>> episodes = new LinkedHashMap<>();
    private final List<Models.Category> liveCats = new ArrayList<>();
    private final List<Models.Category> movieCats = new ArrayList<>();
    private final List<Models.Category> seriesCats = new ArrayList<>();

    private static final Pattern ATTR = Pattern.compile("([a-zA-Z0-9_-]+)=\"([^\"]*)\"");
    private static final Pattern TS = Pattern.compile("\\.ts(?:$|\\?)");
    private static final Pattern VOD_PATH = Pattern.compile("/(?:movies?|series|vod)/");
    private static final Pattern EPISODE_TAIL =
            Pattern.compile("(?i)\\s*[\\[(]?\\bS\\d{1,2}\\s*[ ._-]?\\s*E\\d{1,3}\\b[\\])]?.*$");
    private static final Pattern VIDEO_EXT = Pattern.compile(".*\\.(mp4|mkv|avi|mov|wmv|m4v)(\\?.*)?$");

    private static final Pattern SEASON_EP = Pattern.compile("(?i)\\bS(\\d{1,2})\\s*[ ._-]?\\s*E(\\d{1,3})\\b");

    private static final long DISK_TTL = 12 * 3600 * 1000L;

    public M3uSource(Models.Profile profile) {
        this.p = profile;
        this.cacheKey = XtreamSource.cacheKeyFor(profile);
    }

    private File metaFile() {
        return new File(cacheFile().getAbsolutePath() + ".meta");
    }

    private String[] readMeta() {
        try {
            File f = metaFile();
            if (!f.exists()) return new String[]{"", ""};
            byte[] data = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            in.read(data); in.close();
            String[] lines = new String(data, "UTF-8").split("\n", -1);
            return new String[]{lines.length > 0 ? lines[0] : "", lines.length > 1 ? lines[1] : ""};
        } catch (Exception e) { return new String[]{"", ""}; }
    }

    private void writeMeta(String etag, String lastModified) {
        try {
            FileOutputStream out = new FileOutputStream(metaFile());
            out.write(((etag == null ? "" : etag) + "\n" + (lastModified == null ? "" : lastModified)).getBytes("UTF-8"));
            out.close();
        } catch (Exception ignored) {}
    }

    private File cacheFile() {
        File dir = new File(App.get().getCacheDir(), "m3u");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "m3u_" + Store.sha256(p.m3uUrl == null ? "" : p.m3uUrl)
                .substring(0, 16) + ".txt");
    }

    private static String read(File f) {
        try {
            byte[] data = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int off = 0, n;
            while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
            in.close();
            return new String(data, "UTF-8");
        } catch (Exception e) { return ""; }
    }

    private static void write(File f, String text) {
        try {
            File tmp = new File(f.getAbsolutePath() + ".tmp");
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

    @Override public Models.Profile profile() { return p; }
    @Override public String kind() { return "m3u"; }

    @Override public boolean catalogLoading(String kind) { return (loading || searchLoad.get()) && !loaded; }

    /**
     * Another thread is loading the playlist: a progress search returns at once
     * (reporting {@link SearchProgress#onCatalogLoading}) instead of blocking on the
     * ensureLoaded() monitor for as long as the download takes.
     */
    private final java.util.concurrent.atomic.AtomicBoolean searchLoad =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Loads the playlist for a search. Only one search thread may load it (CAS); the
     * others - and any search while another caller loads - return false at once after
     * {@link SearchProgress#onCatalogLoading}, so they never park on the monitor.
     */
    private boolean loadForSearch(SearchProgress p) throws Exception {
        if (p == null || loaded) { ensureLoaded(); return true; }
        if (error != null && System.currentTimeMillis() - errorAt < 10_000L) throw new Exception(error);
        if (loading || !searchLoad.compareAndSet(false, true)) {
            p.onCatalogLoading();
            return false;
        }
        try {
            ensureLoaded();
        } finally {
            searchLoad.set(false);
        }
        return true;
    }

    /** The playlist holds every kind, so any of them loads it. */
    @Override public void prefetch(String kind) {
        try { ensureLoaded(); } catch (Exception ignored) {}   // kept in error, see catalogError()
    }

    @Override public String catalogError(String kind) { return loaded ? null : error; }

    private synchronized void ensureLoaded() throws Exception {
        if (loaded) return;
        if (error != null && System.currentTimeMillis() - errorAt < 10_000L) throw new Exception(error);
        int gen = generation.get();
        loadGen = gen;
        loading = true;
        CatalogProgress.start("all");
        try {
            ensureLoadedLocked(gen);
        } finally {
            loading = false;
            CatalogProgress.finish();
        }
    }

    private void ensureLoadedLocked(int gen) throws Exception {
        // Same order everywhere: instance monitor, then the per-key lock. Waits for a
        // background clearCache() of this key to finish before reading the cache file.
        synchronized (lockFor(cacheKey)) {
            purgePending(cacheKey, cacheFile(), metaFile());   // clearCache() not yet run
            loadLocked();
        }
        if (generation.get() == gen) {
            loaded = true;
            reloadTried = false;   // a fresh parse succeeded: the reload fallback may run again
        }
    }

    private void loadLocked() throws Exception {
        File f = cacheFile();
        boolean fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < DISK_TTL;
        try {
            if (fresh) {
                parseFile(f);
            } else {
                File tmp = new File(f.getAbsolutePath() + ".tmp");
                try {
                    String[] meta = readMeta();
                    Http.Conditional cond = Http.viaHosts(p.m3uUrl, meta[0], meta[1], 40000);
                    if (cond.code == 304) {
                        if (f.exists() && f.length() > 0) {
                            f.setLastModified(System.currentTimeMillis());
                            parseFile(f);
                            return;
                        }
                        // Stale validator without a cache file: retry unconditionally.
                        cond = Http.viaHosts(p.m3uUrl, null, null, 40000);
                    }
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(Http.maybeGunzip(cond.stream), "UTF-8"));
                    try (BufferedReader in = reader; BufferedWriter writer = new BufferedWriter(
                            new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"))) {
                        parse(in, writer);
                    }
                    if (f.exists() && !f.delete()) { /* overwrite below */ }
                    boolean ok = tmp.renameTo(f);
                    if (ok && f.exists() && f.length() > 0) {
                        writeMeta(cond.etag, cond.lastModified);
                    } else {
                        tmp.delete();
                    }
                } catch (Exception e) {
                    tmp.delete();
                    if (!f.exists()) throw e;
                    parseFile(f);
                }
            }
        } catch (Exception e) {
            error = e.getMessage() == null ? Lang.t("Could not read the playlist") : e.getMessage();
            errorAt = System.currentTimeMillis();
            throw e;
        }
    }

    private void parseFile(File f) throws Exception {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                CatalogProgress.count(new FileInputStream(f), f.length()), "UTF-8"))) {
            parse(in, null);
        }
    }

    private void parse(BufferedReader reader, BufferedWriter cache) throws Exception {
        parse(reader, cache, true);
    }

    private void parse(BufferedReader reader, BufferedWriter cache, boolean toDb) throws Exception {
        channels.clear();
        movies.clear();
        series.clear();
        episodes.clear();
        liveCats.clear();
        movieCats.clear();
        seriesCats.clear();
        String pendingName = null, pendingLogo = "", pendingGroup = "", pendingTvgId = "", pendingNum = "";
        Map<String, java.util.LinkedHashSet<String>> liveGroups = new LinkedHashMap<>();
        Map<String, java.util.LinkedHashSet<String>> movieGroups = new LinkedHashMap<>();
        Map<String, java.util.LinkedHashSet<String>> seriesGroups = new LinkedHashMap<>();

        java.util.Set<String> ids = new java.util.HashSet<>();
        Map<String, String> moved = new java.util.HashMap<>();
        int oldPlace = 0;
        long sig = 1125899906842597L ^ PARSER_VERSION;
        String rawLine;
        int lines = 0;
        while ((rawLine = reader.readLine()) != null) {
            if (++lines % 500 == 0) {
                CatalogProgress.step(channels.size());
                CatalogProgress.movies = movies.size();
                CatalogProgress.series = series.size();
            }
            sig = 31 * sig + rawLine.hashCode();
            if (cache != null) {
                try { cache.write(rawLine); cache.newLine(); } catch (Exception ignored) {}
            }
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            if (line.startsWith("#EXTINF:")) {
                String meta = line.substring(line.indexOf(':') + 1);
                int comma = Util.nameComma(meta);
                String attrs = comma >= 0 ? meta.substring(0, comma) : meta;
                pendingName = comma >= 0 ? meta.substring(comma + 1).trim() : "";
                pendingLogo = ""; pendingGroup = ""; pendingTvgId = ""; pendingNum = "";
                Matcher m = ATTR.matcher(attrs);
                while (m.find()) {
                    String k = m.group(1).toLowerCase(Locale.ROOT);
                    String v = m.group(2);
                    if (k.equals("tvg-logo")) pendingLogo = v;
                    else if (k.equals("group-title")) pendingGroup = v;
                    else if (k.equals("tvg-id")) pendingTvgId = v;
                    else if (k.equals("tvg-chno")) pendingNum = v;
                }
                if (pendingName.isEmpty()) pendingName = pendingTvgId;
                continue;
            }

            if (line.startsWith("#")) continue;
            if (pendingName == null) continue;

            String url = line;
            String name = Util.cleanName(pendingName);
            String group = pendingGroup == null || pendingGroup.isEmpty() ? Lang.t("Other") : pendingGroup;
            String lowerGroup = group.toLowerCase(Locale.ROOT);
            String lowerUrl = url.toLowerCase(Locale.ROOT);
            // The address says it for sure: groups called "Serie A" or "Film" are often channels.
            boolean live = lowerUrl.contains("/live/") || !SEASON_EP.matcher(pendingName).find()
                    && !VOD_PATH.matcher(lowerUrl).find()
                    && (TS.matcher(lowerUrl).find() || !pendingTvgId.isEmpty() && lowerUrl.contains(".m3u8"));
            Matcher se = SEASON_EP.matcher(pendingName);

            boolean hasSe = se.find();
            boolean byGroup = hasSe || lowerGroup.contains("series") || lowerGroup.contains("serie")
                    || lowerGroup.contains("shows") || VIDEO_EXT.matcher(lowerUrl).matches()
                    || lowerGroup.contains("movie") || lowerGroup.contains("film") || lowerGroup.contains("vod");
            if (!byGroup) oldPlace++;   // the place that ids held before 2.5.0
            boolean isSeries = !live && (hasSe || lowerGroup.contains("serie") || lowerGroup.contains("shows"));
            boolean isMovie = !live && !isSeries && (VIDEO_EXT.matcher(lowerUrl).matches()
                    || lowerGroup.contains("movie") || lowerGroup.contains("film") || lowerGroup.contains("vod"));

            if (isSeries) {
                String base = EPISODE_TAIL.matcher(pendingName).replaceAll("").trim();
                if (base.isEmpty()) base = name;
                String key = group + "|" + base;
                if (!series.containsKey(key)) {
                    Models.Series s = new Models.Series();
                    s.id = key;
                    s.name = base;
                    s.poster = pendingLogo;
                    s.group = group;
                    series.put(key, s);
                    episodes.put(key, new ArrayList<Models.Episode>());
                    if (!seriesGroups.containsKey(group)) seriesGroups.put(group, new java.util.LinkedHashSet<String>());
                }
                Models.Episode ep = new Models.Episode();
                ep.id = url;
                ep.title = name;
                ep.ext = extOf(url);
                ep.poster = pendingLogo;
                if (hasSe) {
                    ep.season = Util.parseInt(se.group(1), 1);
                    ep.episode = Util.parseInt(se.group(2), 1);
                } else {
                    ep.season = 1;
                    ep.episode = episodes.get(key).size() + 1;
                }
                episodes.get(key).add(ep);
                pendingName = null;
                continue;
            }

            if (isMovie) {
                Models.Movie mv = new Models.Movie();
                mv.id = url;
                mv.name = name;
                mv.poster = pendingLogo;
                mv.ext = extOf(url);
                mv.group = group;
                movies.add(mv);
                if (!movieGroups.containsKey(group)) movieGroups.put(group, new java.util.LinkedHashSet<String>());
                pendingName = null;
                continue;
            }

            Models.Channel ch = new Models.Channel();
            ch.name = pendingName.trim();
            ch.id = url;
            if (!pendingTvgId.isEmpty()) {
                // Not the place in the list: it moves when the provider adds a channel.
                String base = pendingTvgId + "|" + ch.name;
                ch.id = base;
                for (int n = 2; !ids.add(ch.id); n++) ch.id = base + "|" + n;
                if (!byGroup) moved.put(pendingTvgId + "|" + oldPlace, ch.id);
            }
            ch.logo = pendingLogo;
            ch.group = group;
            ch.epgId = pendingTvgId;
            ch.num = pendingNum;
            ch.url = url;
            channels.add(ch);
            if (!liveGroups.containsKey(group)) liveGroups.put(group, new java.util.LinkedHashSet<String>());
            pendingName = null;
        }

        for (String g : liveGroups.keySet()) liveCats.add(new Models.Category(g, g));
        for (String g : movieGroups.keySet()) movieCats.add(new Models.Category(g, g));
        for (String g : seriesGroups.keySet()) seriesCats.add(new Models.Category(g, g));
        // A login page or an empty answer must not replace the saved list.
        if (channels.isEmpty() && movies.isEmpty() && series.isEmpty()) {
            throw new java.io.IOException(Lang.t("The answer was not a playlist. Check the address."));
        }
        parsedSig = sig;
        if (toDb) {
            App.get().store.moveChannelIds(p, moved);
            writeDb(loadGen);
        }
        if (cache != null) cache.flush();
    }

    private static final int DB_BATCH = 2000;

    private static boolean hasDuplicateIds(List<String> ids) {
        java.util.HashSet<String> seen = new java.util.HashSet<>(ids.size() * 2);
        for (String id : ids) if (!seen.add(id)) return true;
        return false;
    }

    /**
     * Mirrors the parsed lists into CatalogDb. Any failure leaves dbReady false and
     * the in-memory lists keep serving every read exactly as before. Skips the whole
     * write when the DB already holds this exact playlist (same signature, counts and
     * search index), so a new instance for the same profile neither clears nor rebuilds.
     */
    private void writeDb(int gen) {
        dbReady = false;
        liveInDb = moviesInDb = seriesInDb = false;
        liveRows = movieRows = seriesRows = 0;
        memoryReleased = false;
        episodesInMemory.clear();
        CatalogDb db;
        try {
            db = CatalogDb.get(App.get());
            if (db == null || db.getWritableDatabase().isReadOnly()) return;
        } catch (Exception e) {
            App.logError(Lang.t("M3U catalogue"), e);
            return;
        }
        List<String> ids = new ArrayList<>(channels.size());
        for (Models.Channel c : channels) ids.add(c.id);
        final boolean live = !hasDuplicateIds(ids);
        ids = new ArrayList<>(movies.size());
        for (Models.Movie m : movies) ids.add(m.id);
        final boolean mov = !hasDuplicateIds(ids);
        ids = null;
        // DB keeps one row per (season, episode) and returns them sorted;
        // duplicates or an unsorted season stay in memory to keep behaviour.
        java.util.HashSet<String> clashes = new java.util.HashSet<>();
        for (Map.Entry<String, List<Models.Episode>> e : episodes.entrySet()) {
            java.util.HashSet<String> keys = new java.util.HashSet<>();
            Map<Integer, Integer> lastEp = new java.util.HashMap<>();
            for (Models.Episode ep : e.getValue()) {
                Integer prev = lastEp.put(ep.season, ep.episode);
                if (!keys.add(ep.season + "x" + ep.episode)
                        || (prev != null && prev > ep.episode)) { clashes.add(e.getKey()); break; }
            }
        }
        boolean ok = false;
        // Per-key lock: a second instance waits here and then finds the DB complete.
        synchronized (lockFor(cacheKey)) {
            if (generation.get() != gen) return;   // cache cleared meanwhile
            db.beginImport();
            try {
                if (!dbHolds(db, live, mov)) {
                    if (!db.clearProfile(cacheKey)) return;   // a bulk import is running elsewhere
                    CatalogProgress.step(channels.size());
                    CatalogProgress.movies = movies.size();
                    CatalogProgress.series = series.size();
                    CatalogProgress.save((live ? channels.size() : 0) + (mov ? movies.size() : 0) + series.size());
                    db.beginBulk();
                    try {
                        if (live) for (int i = 0; i < channels.size(); i += DB_BATCH) {
                            db.insertChannels(cacheKey, channels.subList(i, Math.min(channels.size(), i + DB_BATCH)));
                            CatalogProgress.saved(DB_BATCH);
                        }
                        if (live) db.applyMoves(cacheKey, App.get().store.channelMoves(p));
                        if (mov) for (int i = 0; i < movies.size(); i += DB_BATCH) {
                            db.insertMovies(cacheKey, movies.subList(i, Math.min(movies.size(), i + DB_BATCH)));
                            CatalogProgress.saved(DB_BATCH);
                        }
                        db.insertSeries(cacheKey, new ArrayList<>(series.values()));
                        for (Map.Entry<String, List<Models.Episode>> e : episodes.entrySet()) {
                            if (!clashes.contains(e.getKey())) db.insertEpisodes(cacheKey, e.getKey(), e.getValue());
                            CatalogProgress.saved(1);
                        }
                        db.commitBulk();
                    } finally {
                        db.endBulk();
                    }
                    db.finishImport();
                    db.setSignature(cacheKey, SIG_TYPE, parsedSig);
                    List<Models.Category> cats = new ArrayList<>();
                    for (Models.Channel ch : channels) cats.add(new Models.Category(ch.group, ch.group));
                    try { db.tidy(cacheKey, cats); } catch (Exception e) { App.logError("tidy", e); }
                }
                ok = true;
            } catch (Exception e) {
                App.logError(Lang.t("M3U catalogue"), e);
            } finally {
                db.endImport();
            }
        }
        if (!ok || generation.get() != gen) return;
        episodesInMemory.addAll(clashes);
        liveRows = live ? channels.size() : 0;
        movieRows = mov ? movies.size() : 0;
        seriesRows = series.size();
        liveInDb = live;
        moviesInDb = mov;
        seriesInDb = true;
        dbReady = true;
        if (liveInDb && moviesInDb && seriesInDb) releaseMemory();
    }

    /** True when the DB already holds exactly this parse (signature, counts, search index). */
    private boolean dbHolds(CatalogDb db, boolean live, boolean mov) {
        Long sig = db.signature(cacheKey, SIG_TYPE);
        if (sig == null || sig != parsedSig) return false;
        if (db.count(cacheKey, "live") != (live ? channels.size() : 0)) return false;
        if (db.count(cacheKey, "movies") != (mov ? movies.size() : 0)) return false;
        return db.count(cacheKey, "series") == series.size();
    }

    /**
     * Drops the parsed lists once CatalogDb serves every kind, so memory stays flat
     * regardless of playlist size. Category lists are small and stay. Series whose
     * episodes could not go to the DB (see episodesInMemory) keep their episode list.
     */
    private synchronized void releaseMemory() {
        channels.clear();
        ((ArrayList<Models.Channel>) channels).trimToSize();
        movies.clear();
        ((ArrayList<Models.Movie>) movies).trimToSize();
        series.clear();
        synchronized (episodesInMemory) {
            episodes.keySet().retainAll(episodesInMemory);
        }
        memoryReleased = true;
        reloadTried = false;
    }

    /**
     * Fallback when the DB stops serving after a release: parse the cached playlist
     * back into memory (no DB write) and serve from the lists as before. One try only.
     */
    private synchronized void reloadFromCache() {
        if (!memoryReleased || reloadTried) return;
        reloadTried = true;
        dbReady = false;
        liveInDb = moviesInDb = seriesInDb = false;
        File f = cacheFile();
        try {
            if (!f.exists() || f.length() == 0) throw new java.io.FileNotFoundException(f.getName());
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try { parse(r, null, false); } finally { r.close(); }
            episodesInMemory.clear();
            memoryReleased = false;
        } catch (Exception e) {
            App.logError(Lang.t("M3U catalogue"), e);
            // No usable cache: let the next ensureLoaded() fetch the playlist again.
            memoryReleased = false;
            loaded = false;
        }
    }

    /**
     * The catalogue to read {@code kind} from, or null to use the memory lists.
     * The row count must match the parsed list so a foreign clear (same key) or a
     * half-written import never shows an empty or partial list.
     */
    private CatalogDb dbFor(String kind) {
        CatalogDb db = dbCheck(kind);
        if (db == null && memoryReleased) reloadFromCache();
        return db;
    }

    private CatalogDb dbCheck(String kind) {
        if (!dbReady) return null;
        int expected;
        if ("live".equals(kind)) { if (!liveInDb) return null; expected = liveRows; }
        else if ("movies".equals(kind)) { if (!moviesInDb) return null; expected = movieRows; }
        else { if (!seriesInDb) return null; expected = seriesRows; }
        try {
            CatalogDb db = CatalogDb.get(App.get());
            return db != null && db.count(cacheKey, kind) == expected ? db : null;
        } catch (Exception e) {
            return null;
        }
    }

    /* Snapshots of the memory lists, taken under the same monitor as parse()/reloadFromCache(). */
    private synchronized List<Models.Channel> memChannels() { return new ArrayList<>(channels); }
    private synchronized List<Models.Movie> memMovies() { return new ArrayList<>(movies); }
    private synchronized List<Models.Series> memSeries() { return new ArrayList<>(series.values()); }
    private synchronized List<Models.Episode> memEpisodes(String seriesId) {
        List<Models.Episode> l = episodes.get(seriesId);
        return l == null ? null : new ArrayList<>(l);
    }
    private synchronized int memCount(String kind) {
        return "live".equals(kind) ? channels.size() : "movies".equals(kind) ? movies.size() : series.size();
    }

    private static String extOf(String url) {
        String clean = url;
        int q = clean.indexOf('?');
        if (q >= 0) clean = clean.substring(0, q);
        int dot = clean.lastIndexOf('.');
        if (dot >= 0 && dot > clean.lastIndexOf('/')) return clean.substring(dot + 1);
        return "mp4";
    }

    @Override public List<Models.Category> liveCategories() throws Exception {
        ensureLoaded();
        return new ArrayList<>(liveCats);
    }

    @Override public List<Models.Channel> live(String categoryId) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) return db.live(cacheKey, categoryId);
        List<Models.Channel> all = memChannels();
        if (categoryId == null || categoryId.isEmpty()) return all;
        List<Models.Channel> out = new ArrayList<>();
        for (Models.Channel c : all) if (categoryId.equals(c.group)) out.add(c);
        return out;
    }

    @Override public List<Models.Category> movieCategories() throws Exception {
        ensureLoaded();
        return new ArrayList<>(movieCats);
    }

    @Override public List<Models.Movie> movies(String categoryId) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("movies");
        if (db != null) return db.movies(cacheKey, categoryId);
        List<Models.Movie> all = memMovies();
        if (categoryId == null || categoryId.isEmpty()) return all;
        List<Models.Movie> out = new ArrayList<>();
        for (Models.Movie m : all) if (categoryId.equals(m.group)) out.add(m);
        return out;
    }

    @Override public List<Models.Category> seriesCategories() throws Exception {
        ensureLoaded();
        return new ArrayList<>(seriesCats);
    }

    @Override public List<Models.Series> seriesList(String categoryId) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("series");
        if (db != null) return db.series(cacheKey, categoryId);
        List<Models.Series> out = new ArrayList<>();
        for (Models.Series s : memSeries()) {
            if (categoryId == null || categoryId.isEmpty() || categoryId.equals(s.group)) out.add(s);
        }
        return out;
    }

    @Override public List<Models.Season> seasons(String seriesId) throws Exception {
        ensureLoaded();
        List<Models.Season> out = new ArrayList<>();
        List<Models.Episode> all = null;
        CatalogDb db = dbFor("series");
        if (db != null && seriesId != null && !episodesInMemory.contains(seriesId)) {
            all = db.episodesFor(cacheKey, seriesId);
            // The episodes table keeps no poster; the parser gave every episode its own
            // logo, so take them from the memory list while it still exists.
            List<Models.Episode> mem = memEpisodes(seriesId);
            if (memoryReleased && mem == null) {
                // Lists released: the parser gave the series the first episode's logo.
                List<Models.Series> s = db.seriesByIds(cacheKey,
                        java.util.Collections.singletonList(seriesId));
                String poster = s.isEmpty() ? null : s.get(0).poster;
                if (poster != null) for (Models.Episode e : all) e.poster = poster;
            } else if (mem != null && mem.size() == all.size()) {
                Map<String, String> posters = new java.util.HashMap<>();
                for (Models.Episode e : mem) posters.put(e.season + "x" + e.episode, e.poster);
                for (Models.Episode e : all) {
                    String poster = posters.get(e.season + "x" + e.episode);
                    if (poster != null) e.poster = poster;
                }
            } else {
                all = null;   // mismatch: fall back to memory below
            }
        }
        if (all == null) all = memEpisodes(seriesId);
        if (all == null) return out;
        Map<Integer, Models.Season> byNum = new java.util.TreeMap<>();
        for (Models.Episode e : all) {
            Models.Season s = byNum.get(e.season);
            if (s == null) { s = new Models.Season(); s.number = e.season; byNum.put(e.season, s); }
            s.episodes.add(e);
        }
        out.addAll(byNum.values());
        return out;
    }

    @Override public int liveCount() {
        try { ensureLoaded(); } catch (Exception e) { return 0; }
        CatalogDb db = dbFor("live");
        return db != null ? db.count(cacheKey, "live") : memCount("live");
    }

    @Override public int movieCount() {
        try { ensureLoaded(); } catch (Exception e) { return 0; }
        CatalogDb db = dbFor("movies");
        return db != null ? db.count(cacheKey, "movies") : memCount("movies");
    }

    @Override public int seriesCount() {
        try { ensureLoaded(); } catch (Exception e) { return 0; }
        CatalogDb db = dbFor("series");
        return db != null ? db.count(cacheKey, "series") : memCount("series");
    }

    @Override public List<Models.Channel> livePage(String categoryId, int limit, int offset) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) return db.livePage(cacheKey, categoryId, limit, offset);
        return Source.super.livePage(categoryId, limit, offset);
    }

    @Override public List<Models.Channel> livePageIn(List<String> categories, List<String> excluded,
                                                     int limit, int offset) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) return db.livePageIn(cacheKey, categories, excluded, limit, offset);
        return Source.super.livePageIn(categories, excluded, limit, offset);
    }

    @Override public List<Models.Channel> livePageAfter(List<String> categories, List<String> excluded,
                                                        long afterRowid, int limit) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) return db.livePageAfter(cacheKey, categories, excluded, afterRowid, limit);
        return Source.super.livePageAfter(categories, excluded, afterRowid, limit);
    }

    @Override public Models.Channel liveNeighbor(String categoryId, String channelId, int direction)
            throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) return db.liveNeighbor(cacheKey, categoryId, channelId, direction);
        return Source.super.liveNeighbor(categoryId, channelId, direction);
    }

    @Override public void scanLive(ChannelVisitor visitor) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) { db.scanLive(cacheKey, visitor); return; }
        Source.super.scanLive(visitor);
    }

    @Override public void eachLive(EachChannel visitor) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) { db.eachLive(cacheKey, null, visitor); return; }
        Source.super.eachLive(visitor);
    }

    @Override public void eachLive(List<String> categories, EachChannel visitor) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) { db.eachLive(cacheKey, categories, visitor); return; }
        Source.super.eachLive(categories, visitor);
    }

    @Override public Models.Channel channelById(String id) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) return db.liveById(cacheKey, id);
        return Source.super.channelById(id);
    }

    @Override public boolean moveLive(Store.Move move) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db == null) return false;
        App.get().store.addChannelMove(p, move);
        return db.moveLive(cacheKey, move.groups, move.id, move.anchor, move.after);
    }

    @Override public List<Models.Channel> liveByIds(List<String> ids) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("live");
        if (db != null) return db.liveByIds(cacheKey, ids);
        return Source.super.liveByIds(ids);
    }

    @Override public List<Models.Movie> moviesPage(String categoryId, int limit, int offset) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("movies");
        if (db != null) return db.moviesPage(cacheKey, categoryId, limit, offset);
        return Source.super.moviesPage(categoryId, limit, offset);
    }

    @Override public List<Models.Movie> moviesPageIn(List<String> categories, int limit, int offset)
            throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("movies");
        if (db != null) return db.moviesPageIn(cacheKey, categories, limit, offset);
        return Source.super.moviesPageIn(categories, limit, offset);
    }

    @Override public List<Models.Movie> moviesSorted(List<String> categories, int sort,
                                                  int limit, int offset) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("movies");
        if (db != null) return db.moviesSorted(cacheKey, categories, sort, limit, offset);
        return Source.super.moviesSorted(categories, sort, limit, offset);
    }

    @Override public List<Models.Movie> moviesPageAfter(List<String> categories, long afterRowid,
                                                        int limit) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("movies");
        if (db != null) return db.moviesPageAfter(cacheKey, categories, afterRowid, limit);
        return Source.super.moviesPageAfter(categories, afterRowid, limit);
    }

    @Override public List<Models.Movie> moviesByIds(List<String> ids) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("movies");
        if (db != null) return db.moviesByIds(cacheKey, ids);
        return Source.super.moviesByIds(ids);
    }

    @Override public List<Models.Series> seriesPage(String categoryId, int limit, int offset) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("series");
        if (db != null) return db.seriesPage(cacheKey, categoryId, limit, offset);
        return Source.super.seriesPage(categoryId, limit, offset);
    }

    @Override public List<Models.Series> seriesPageIn(List<String> categories, int limit, int offset)
            throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("series");
        if (db != null) return db.seriesPageIn(cacheKey, categories, limit, offset);
        return Source.super.seriesPageIn(categories, limit, offset);
    }

    @Override public List<Models.Series> seriesSorted(List<String> categories, int sort,
                                                  int limit, int offset) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("series");
        if (db != null) return db.seriesSorted(cacheKey, categories, sort, limit, offset);
        return Source.super.seriesSorted(categories, sort, limit, offset);
    }

    @Override public List<Models.Series> seriesPageAfter(List<String> categories, long afterRowid,
                                                         int limit) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("series");
        if (db != null) return db.seriesPageAfter(cacheKey, categories, afterRowid, limit);
        return Source.super.seriesPageAfter(categories, afterRowid, limit);
    }

    @Override public List<Models.Series> seriesByIds(List<String> ids) throws Exception {
        ensureLoaded();
        CatalogDb db = dbFor("series");
        if (db != null) return db.seriesByIds(cacheKey, ids);
        return Source.super.seriesByIds(ids);
    }

    @Override public List<Models.Channel> searchLive(String q, int limit, java.util.Collection<String> cats,
                                                SearchProgress p) throws Exception {
        if (!loadForSearch(p)) return new ArrayList<>();
        CatalogDb db = dbFor("live");
        return db != null ? db.searchLive(cacheKey, q, limit, cats, p)
                : Source.super.searchLive(q, limit, cats, p);
    }

    @Override public List<Models.Movie> searchMovies(String q, int limit, java.util.Collection<String> cats,
                                                SearchProgress p) throws Exception {
        if (!loadForSearch(p)) return new ArrayList<>();
        CatalogDb db = dbFor("movies");
        return db != null ? db.searchMovies(cacheKey, q, limit, cats, p)
                : Source.super.searchMovies(q, limit, cats, p);
    }

    @Override public List<Models.Series> searchSeries(String q, int limit, java.util.Collection<String> cats,
                                                SearchProgress p) throws Exception {
        if (!loadForSearch(p)) return new ArrayList<>();
        CatalogDb db = dbFor("series");
        return db != null ? db.searchSeries(cacheKey, q, limit, cats, p)
                : Source.super.searchSeries(q, limit, cats, p);
    }

    @Override public List<Models.Program> shortEpg(String streamId, int limit) {
        return new ArrayList<>();
    }

    @Override public String liveUrl(Models.Channel ch) { return ch.url; }
    @Override public String liveUrlAlt(Models.Channel ch) { return ""; }
    @Override public String movieUrl(Models.Movie m) { return m.id; }
    @Override public String episodeUrl(Models.Episode ep) { return ep.id; }
    @Override public String archiveUrl(String channelId, long start, int minutes) { return ""; }
    @Override public String archiveUrlAlt(String channelId, long start, int minutes) { return ""; }
    @Override public boolean tidy() throws Exception { return CatalogDb.get(App.get()).tidy(cacheKey, liveCategories()); }

    @Override public int[] tidyStats() { return CatalogDb.get(App.get()).tidyStats(cacheKey); }

    @Override public String testHost(String host) {
        long t = System.currentTimeMillis();
        try {
            Http.stream(Util.swapHost(p.m3uUrl, host), 8000).close();
            App.get().store.markHostGood(host);
            return Lang.t("works (") + (System.currentTimeMillis() - t) + " ms)";
        } catch (Exception e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            return m.startsWith("HTTP ") && !HostPlan.down(e, 0) ? Lang.t("answers, but refuses (") + m + ")" : Lang.t("does not answer");
        }
    }

    @Override public String epgUrl() { return p.epgUrl == null ? "" : p.epgUrl; }
    /** Keys whose DB rows/cache files must be purged before the next load. */
    private static final java.util.Set<String> PENDING_CLEAR =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());

    /** Runs a pending purge of {@code key}; caller holds lockFor(key). */
    private static void purgePending(String key, File cache, File meta) {
        if (!PENDING_CLEAR.remove(key)) return;
        // clearProfile() refuses while a bulk import is open elsewhere; retry briefly.
        for (int i = 0; i < 20; i++) {
            try { if (CatalogDb.get(App.get()).clearProfile(key)) break; }
            catch (Exception e) { break; }
            try { Thread.sleep(500); } catch (InterruptedException e) { break; }
        }
        try { cache.delete(); } catch (Exception ignored) {}
        try { meta.delete(); } catch (Exception ignored) {}
    }

    @Override public void clearCache() {
        // Non-blocking on the UI thread: invalidate this instance at once (a running
        // load/import sees the new generation and never marks itself ready) and purge
        // in the background under the same per-key lock as writeDb(). The next load
        // (this or a new instance) runs a still-pending purge first.
        final String key = cacheKey;
        final File cache = cacheFile();
        final File meta = metaFile();
        // Mark the purge pending before bumping the generation: a concurrent
        // ensureLoaded() either sees the new generation and runs purgePending()
        // itself, or still holds the old generation and never marks itself ready.
        PENDING_CLEAR.add(key);
        generation.incrementAndGet();
        dbReady = false;
        liveInDb = moviesInDb = seriesInDb = false;
        liveRows = movieRows = seriesRows = 0;
        memoryReleased = false;
        reloadTried = false;
        loaded = false;
        error = null;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                synchronized (lockFor(key)) {
                    purgePending(key, cache, meta);
                }
            }
        }, "m3u-clear");
        t.setDaemon(true);
        t.start();
    }
}
