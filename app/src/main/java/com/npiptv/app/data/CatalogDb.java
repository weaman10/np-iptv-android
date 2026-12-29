package com.npiptv.app.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.util.ArrayList;
import java.util.List;

/**
 * SQLite catalogue cache for large provider lists.
 * Streaming imports write here in batches, and screens read per category
 * instead of keeping the full network payload and duplicate lists in memory.
 */
public final class CatalogDb extends SQLiteOpenHelper {
    private static CatalogDb instance;
    private static final String DB = "np_catalog.db";
    private static final int VERSION = 6;
    public static final long TTL = 24 * 3600 * 1000L;

    public static synchronized CatalogDb get(Context c) {
        if (instance == null) instance = new CatalogDb(c.getApplicationContext());
        return instance;
    }

    private CatalogDb(Context c) {
        super(c, DB, null, VERSION);
        // WAL keeps big imports from blocking readers on slow TV flash storage.
        try { setWriteAheadLoggingEnabled(true); } catch (Exception ignored) {}
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        try {
            // WAL + NORMAL is the recommended pair: no fsync per commit, so a
            // 150k row import finishes much faster on slow TV flash.
            db.execSQL("PRAGMA synchronous=NORMAL");
            db.execSQL("PRAGMA cache_size=-6000");
            db.execSQL("PRAGMA temp_store=MEMORY");
        } catch (Exception ignored) {}
        // Caps the -wal file kept after a checkpoint at 8 MB (a big import grows it far
        // beyond that). The pragma returns a row, so it goes through a query.
        pragma(db, "PRAGMA journal_size_limit=8388608");
    }

    /** Runs a PRAGMA that answers with a row; returns its first value or null. */
    private static String pragma(SQLiteDatabase db, String sql) {
        Cursor c = null;
        try {
            c = db.rawQuery(sql, null);
            return c.moveToFirst() ? c.getString(0) : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.close();
        }
    }

    @Override public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        if (db.isReadOnly()) return;
        // Keyset pages are "WHERE profile=? AND rowid>? ORDER BY rowid LIMIT n": an index
        // on (profile) stores the rowid right after it, so SQLite walks it in rowid order
        // without a temp sort. IF NOT EXISTS: existing databases get it without a
        // migration (onUpgrade drops the tables and must not be used for this).
        try {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_live_profile ON live(profile)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_movies_profile ON movies(profile)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_series_profile ON series(profile)");
        } catch (Exception ignored) {}
        // Rows from before schema v4 lack nname, before v5 the sort keys: filled once in the background.
        if (!normReady) startNormBackfill();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE live (profile TEXT NOT NULL, sid TEXT NOT NULL, category TEXT,"
                + " name TEXT, logo TEXT, epg TEXT, num TEXT, archive INTEGER, url TEXT,"
                + " nname TEXT, clean TEXT, hide INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(profile,sid))");
        db.execSQL("CREATE TABLE movies (profile TEXT NOT NULL, id TEXT NOT NULL, category TEXT,"
                + " name TEXT, poster TEXT, ext TEXT, rating TEXT, plot TEXT,"
                + " score REAL, released INTEGER, nname TEXT, PRIMARY KEY(profile,id))");
        db.execSQL("CREATE TABLE series (profile TEXT NOT NULL, id TEXT NOT NULL, category TEXT,"
                + " name TEXT, poster TEXT, plot TEXT, rating TEXT,"
                + " score REAL, released INTEGER, nname TEXT, PRIMARY KEY(profile,id))");
        db.execSQL("CREATE TABLE sync_state (profile TEXT NOT NULL, type TEXT NOT NULL,"
                + " updated INTEGER, PRIMARY KEY(profile,type))");
        db.execSQL("CREATE INDEX idx_live_cat ON live(profile,category)");
        db.execSQL("CREATE INDEX idx_movies_cat ON movies(profile,category)");
        db.execSQL("CREATE INDEX idx_series_cat ON series(profile,category)");
        createEpisodes(db);
        createNameIndexes(db);
        // A fresh database has nothing to backfill.
        markNormDone(db);
        normReady = true;
    }

    /** Lets a search read the index only (a few MB) instead of every wide table row. */
    private static void createNameIndexes(SQLiteDatabase db) {
        for (String t : new String[]{"live", "movies", "series"}) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_" + t + "_nname ON " + t + "(profile,nname,category)");
        }
    }

    private static void createEpisodes(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS episodes (profile TEXT NOT NULL, series_id TEXT NOT NULL,"
                + " season INTEGER, episode INTEGER, title TEXT, ext TEXT, url TEXT,"
                + " PRIMARY KEY(profile,series_id,season,episode))");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_episodes_profile_series ON episodes(profile,series_id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion >= 2) {
            // v3+: additive only, never drop existing catalog tables.
            createEpisodes(db);
            // v4: normalized name for the substring search; existing rows are filled by
            // the background backfill started from onOpen (NULL until then).
            for (String t : new String[]{"live", "movies", "series"}) {
                if (!hasColumn(db, t, "nname")) db.execSQL("ALTER TABLE " + t + " ADD COLUMN nname TEXT");
            }
            // v6: the cleaned name and why a row is left out, see Tidy; filled by the next import.
            if (!hasColumn(db, "live", "clean")) {
                db.execSQL("ALTER TABLE live ADD COLUMN clean TEXT");
                db.execSQL("ALTER TABLE live ADD COLUMN hide INTEGER NOT NULL DEFAULT 0");
                db.execSQL("UPDATE sync_state SET updated=1 WHERE type='live'");
            }
            if (oldVersion >= 5) return;
            // v5: sort keys for Filmer/Serier; existing rows are filled by the backfill, and
            // the next import (marked due here) adds the panel's release dates.
            for (String t : new String[]{"movies", "series"}) {
                if (!hasColumn(db, t, "score")) db.execSQL("ALTER TABLE " + t + " ADD COLUMN score REAL");
                if (!hasColumn(db, t, "released")) db.execSQL("ALTER TABLE " + t + " ADD COLUMN released INTEGER");
                db.execSQL("UPDATE sync_state SET updated=1 WHERE type='" + t + "'");
            }
            return;
        }
        db.execSQL("DROP TABLE IF EXISTS live");
        db.execSQL("DROP TABLE IF EXISTS movies");
        db.execSQL("DROP TABLE IF EXISTS series");
        db.execSQL("DROP TABLE IF EXISTS sync_state");
        db.execSQL("DROP TABLE IF EXISTS live_fts");
        db.execSQL("DROP TABLE IF EXISTS movies_fts");
        db.execSQL("DROP TABLE IF EXISTS series_fts");
        onCreate(db);
    }

    /**
     * Short-lived cache for count()/isFresh(): COUNT(*) scans ~150k rows and the
     * screens ask several times per page load / search. Every write path
     * invalidates the entry for its profile+type.
     */
    private static final long STAT_TTL_MS = 4000L;
    private final java.util.Map<String, long[]> countCache = new java.util.HashMap<>();
    private final java.util.Map<String, long[]> freshCache = new java.util.HashMap<>();

    private synchronized void invalidate(String profile, String type) {
        String key = profile + "|" + type;
        countCache.remove(key);
        freshCache.remove(key);
    }

    public synchronized boolean isFresh(String profile, String type) {
        String key = profile + "|" + type;
        long now = System.currentTimeMillis();
        long[] hit = freshCache.get(key);
        if (hit != null && now - hit[1] < STAT_TTL_MS) return hit[0] == 1;
        boolean fresh = false;
        if (count(profile, type) > 0) {
            Cursor c = null;
            try {
                c = getReadableDatabase().rawQuery(
                        "SELECT updated FROM sync_state WHERE profile=? AND type=?",
                        new String[]{profile, type});
                fresh = c.moveToFirst() && now - c.getLong(0) < TTL;
            } catch (Exception e) {
                return false;
            } finally {
                if (c != null) c.close();
            }
        }
        freshCache.put(key, new long[]{fresh ? 1 : 0, now});
        return fresh;
    }

    /**
     * Outer transaction around a whole catalogue refresh (clear + import + mark):
     * with WAL, readers keep seeing the previous snapshot until commit. Not
     * synchronized on purpose - the monitor must stay free for readers.
     * Same thread must call begin/commit/end.
     */
    public void beginBulk() {
        // bulkLock orders this against clearProfile(): it either finishes before
        // the bulk transaction opens, or sees bulkOpen() and skips.
        synchronized (bulkLock) {
            bulkDepth.incrementAndGet();
            try {
                getWritableDatabase().beginTransaction();
            } catch (RuntimeException e) {
                bulkDepth.decrementAndGet();
                throw e;
            }
        }
    }

    public void commitBulk() { getWritableDatabase().setTransactionSuccessful(); }

    public void endBulk() {
        try { getWritableDatabase().endTransaction(); } catch (Exception ignored) {}
        bulkDepth.decrementAndGet();
        synchronized (this) { countCache.clear(); freshCache.clear(); }
    }

    private final Object bulkLock = new Object();
    private final java.util.concurrent.atomic.AtomicInteger bulkDepth =
            new java.util.concurrent.atomic.AtomicInteger();

    /** True between beginBulk() and endBulk(): a long import owns the write connection. */
    public boolean bulkOpen() { return bulkDepth.get() > 0; }

    /** Stores a content signature (e.g. a playlist hash) in sync_state; cleared with the profile. */
    public void setSignature(String profile, String type, long sig) {
        ContentValues v = new ContentValues();
        v.put("profile", profile);
        v.put("type", type);
        v.put("updated", sig);
        try {
            getWritableDatabase().insertWithOnConflict("sync_state", null, v,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    /** The signature stored by setSignature(), or null when none. */
    public synchronized Long signature(String profile, String type) {
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery(
                    "SELECT updated FROM sync_state WHERE profile=? AND type=?",
                    new String[]{profile, type});
            return c.moveToFirst() && !c.isNull(0) ? c.getLong(0) : null;
        } catch (Exception e) {
            return null;
        } finally { if (c != null) c.close(); }
    }

    public void mark(String profile, String type) {
        ContentValues v = new ContentValues();
        v.put("profile", profile);
        v.put("type", type);
        v.put("updated", System.currentTimeMillis());
        try {
            getWritableDatabase().insertWithOnConflict("sync_state", null, v,
                    SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
        invalidate(profile, type);
    }

    /**
     * Refreshes query-planner statistics once after a finished import (called by
     * the sync methods after commit, never from page loads). PRAGMA optimize only
     * analyses tables whose stats are stale, so it is cheap when nothing changed.
     */
    public void finishImport() {
        try { getWritableDatabase().execSQL("PRAGMA optimize"); } catch (Exception ignored) {}
        // Hand the pages of the (possibly huge) import transaction back to the main
        // file and shrink the -wal. Only when no other bulk import is writing.
        if (!bulkOpen()) {
            try { pragma(getWritableDatabase(), "PRAGMA wal_checkpoint(TRUNCATE)"); }
            catch (Exception ignored) {}
        }
    }

    /**
     * Counts imports that write without beginBulk() (movies, series, category repair):
     * raise with beginImport(), lower with endImport() in a finally block. VACUUM
     * stays away while it is above zero.
     */
    private final java.util.concurrent.atomic.AtomicInteger importing =
            new java.util.concurrent.atomic.AtomicInteger();

    public void beginImport() { importing.incrementAndGet(); }

    public void endImport() {
        if (importing.decrementAndGet() < 0) importing.set(0);
    }

    private boolean importBusy() { return bulkOpen() || importing.get() > 0; }

    private static final long VACUUM_MIN_BYTES = 20L * 1024 * 1024;
    private static final long VACUUM_EVERY_MS = 7L * 24 * 3600 * 1000;

    /**
     * VACUUM, but only when it pays off: no import running, database over 20 MB, more
     * than 25 % free pages and at least 7 days since the last run. Blocking work -
     * call from a background thread. Returns true when it vacuumed.
     */
    public boolean vacuumIfWorthwhile() {
        try {
            if (importBusy()) return false;
            SQLiteDatabase db = getWritableDatabase();
            java.io.File f = new java.io.File(db.getPath());
            if (f.length() < VACUUM_MIN_BYTES) return false;
            long now = System.currentTimeMillis();
            long last = 0;
            Cursor c = null;
            try {
                c = db.rawQuery("SELECT updated FROM sync_state WHERE profile='_meta' AND type='vacuum'", null);
                if (c.moveToFirst()) last = c.getLong(0);
            } finally { if (c != null) c.close(); }
            if (now - last < VACUUM_EVERY_MS) return false;
            long pages = parseLong(pragma(db, "PRAGMA page_count"));
            long free = parseLong(pragma(db, "PRAGMA freelist_count"));
            if (pages <= 0 || free * 100 < pages * 25) return false;
            // VACUUM rewrites the whole file: it needs room for a full copy (plus margin).
            // Without it the attempt is skipped entirely (and retried on the next start).
            if (f.getParentFile() == null
                    || f.getParentFile().getUsableSpace() < (long) (f.length() * 1.2)) return false;
            if (importBusy()) return false;
            boolean ok = false;
            try {
                // An import that starts now simply waits for the write lock.
                db.execSQL("VACUUM");
                ok = true;
            } catch (Exception ignored) {
            } finally {
                // Stamp success and failure alike: a failing VACUUM is not retried on every
                // start, only after the next 7 days.
                try {
                    ContentValues v = new ContentValues();
                    v.put("profile", "_meta");
                    v.put("type", "vacuum");
                    v.put("updated", System.currentTimeMillis());
                    db.insertWithOnConflict("sync_state", null, v, SQLiteDatabase.CONFLICT_REPLACE);
                } catch (Exception ignored) {}
            }
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    private static long parseLong(String s) {
        try { return s == null ? 0 : Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    public void clear(String profile, String type) {
        invalidate(profile, type);
        try {
            String table = type.equals("live") ? "live" : type.equals("movies") ? "movies" : "series";
            getWritableDatabase().delete(table, "profile=?", new String[]{profile});
            getWritableDatabase().delete("sync_state", "profile=? AND type=?",
                    new String[]{profile, type});
        } catch (Exception ignored) {}
    }

    /**
     * Deletes all rows of a profile. Returns false (and deletes nothing) while a bulk import is
     * open. No write here holds this monitor: SQLite orders the writers, and an importer that owns
     * the write connection would wait forever for a monitor whose owner waits for the connection.
     */
    public boolean clearProfile(String profile) {
        synchronized (bulkLock) {
            if (bulkOpen()) return false;
            invalidate(profile, "live");
            invalidate(profile, "movies");
            invalidate(profile, "series");
            SQLiteDatabase db = null;
            boolean began = false;
            try {
                db = getWritableDatabase();
                db.beginTransaction();
                began = true;
                db.delete("live", "profile=?", new String[]{profile});
                db.delete("movies", "profile=?", new String[]{profile});
                db.delete("series", "profile=?", new String[]{profile});
                // Only M3uSource writes episodes; Xtream loads them on demand and never
                // stores rows here, so this cannot touch Xtream data.
                try { db.delete("episodes", "profile=?", new String[]{profile}); } catch (Exception ignored) {}
                db.delete("sync_state", "profile=?", new String[]{profile});
                db.setTransactionSuccessful();
            } catch (Exception ignored) {
            } finally {
                try { if (began) db.endTransaction(); }
                catch (Exception ignored) {}
            }
            return true;
        }
    }

    public synchronized int count(String profile, String type) {
        String key = profile + "|" + type;
        long now = System.currentTimeMillis();
        long[] hit = countCache.get(key);
        if (hit != null && now - hit[1] < STAT_TTL_MS) return (int) hit[0];
        Cursor c = null;
        try {
            String table = type.equals("live") ? "live" : type.equals("movies") ? "movies" : "series";
            c = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM " + table + " WHERE profile=?", new String[]{profile});
            int n = c.moveToFirst() ? c.getInt(0) : 0;
            countCache.put(key, new long[]{n, now});
            return n;
        } catch (Exception e) {
            return 0;
        } finally {
            if (c != null) c.close();
        }
    }

    /** Rows whose category is empty (the panel did not send category_id). */
    public synchronized int countWithoutCategory(String profile, String type) {
        Cursor c = null;
        try {
            String table = type.equals("movies") ? "movies" : "series";
            c = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM " + table
                            + " WHERE profile=? AND (category IS NULL OR category='')",
                    new String[]{profile});
            return c.moveToFirst() ? c.getInt(0) : 0;
        } catch (Exception e) {
            return 0;
        } finally {
            if (c != null) c.close();
        }
    }

    /**
     * Writes rows 50 at a time with one prepared statement. The call into SQLite costs more than the
     * row itself, so this is many times faster than one insert (or ContentValues) per row.
     */
    private static final class Rows {
        private static final int AT_ONCE = 50;   // times 11 columns: below SQLite's 999 values per statement
        private final SQLiteDatabase db;
        private final String into;
        private final int width;
        private final List<Object> values = new ArrayList<>();
        private SQLiteStatement full;

        Rows(SQLiteDatabase db, String table, String columns) {
            this.db = db;
            into = "INSERT OR REPLACE INTO " + table + "(" + columns + ") VALUES";
            width = columns.split(",").length;
        }

        void add(Object... row) {
            java.util.Collections.addAll(values, row);
            if (values.size() < AT_ONCE * width) return;
            if (full == null) full = prepare(AT_ONCE);
            write(full);
        }

        private SQLiteStatement prepare(int rows) {
            StringBuilder sql = new StringBuilder(into);
            for (int r = 0; r < rows; r++) {
                sql.append(r == 0 ? "(" : ",(");
                for (int i = 0; i < width; i++) sql.append(i == 0 ? "?" : ",?");
                sql.append(')');
            }
            return db.compileStatement(sql.toString());
        }

        private void write(SQLiteStatement st) {
            for (int i = 0; i < values.size(); i++) {
                Object v = values.get(i);
                if (v == null) st.bindNull(i + 1);
                else if (v instanceof Integer || v instanceof Long) st.bindLong(i + 1, ((Number) v).longValue());
                else if (v instanceof Number) st.bindDouble(i + 1, ((Number) v).doubleValue());
                else st.bindString(i + 1, (String) v);
            }
            st.executeInsert();
            values.clear();
        }

        void finish() {
            if (full != null) full.close();
            if (values.isEmpty()) return;
            SQLiteStatement rest = prepare(values.size() / width);
            write(rest);
            rest.close();
        }
    }

    public void insertChannels(String profile, List<Models.Channel> list) {
        if (list == null || list.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Rows out = new Rows(db, "live", "profile,sid,category,name,nname,logo,epg,num,archive,url,clean");
            // Cleaned here already, so that tidy() only has to write the few rows it hides or completes.
            boolean tidy = Store.get(com.npiptv.app.App.get()).tidyList();
            for (Models.Channel ch : list) {
                String clean = tidy ? Tidy.clean(ch.name) : null;
                if (clean != null && clean.equals(ch.name)) clean = null;
                out.add(profile, ch.id, ch.group, ch.name, Util.normUncached(ch.name), ch.logo, ch.epgId,
                        ch.num, ch.archive ? 1 : 0, ch.url, clean);
            }
            out.finish();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        invalidate(profile, "live");
    }

    public void insertMovies(String profile, List<Models.Movie> list) {
        if (list == null || list.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Rows out = new Rows(db, "movies", "profile,id,category,name,nname,poster,ext,rating,score,released,plot");
            for (Models.Movie m : list) {
                out.add(profile, m.id, m.group, m.name, Util.normUncached(m.name), m.poster, m.ext,
                        m.rating, VodFilter.score(m.rating), VodFilter.released(m.released, m.name), "");
            }
            out.finish();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        invalidate(profile, "movies");
    }

    public void insertSeries(String profile, List<Models.Series> list) {
        if (list == null || list.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Rows out = new Rows(db, "series", "profile,id,category,name,nname,poster,plot,rating,score,released");
            for (Models.Series s : list) {
                out.add(profile, s.id, s.group, s.name, Util.normUncached(s.name), s.poster, s.plot,
                        s.rating, VodFilter.score(s.rating), VodFilter.released(s.released, s.name));
            }
            out.finish();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        invalidate(profile, "series");
    }

    /** Episode rows; Models.Episode has no url field, so the stream id is kept in "url". */
    public void insertEpisodes(String profile, String seriesId, List<Models.Episode> list) {
        if (list == null || list.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Rows out = new Rows(db, "episodes", "profile,series_id,season,episode,title,ext,url");
            for (Models.Episode e : list) {
                out.add(profile, seriesId, e.season, e.episode, e.title, e.ext, e.id);
            }
            out.finish();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<Models.Episode> episodesFor(String profile, String seriesId) {
        List<Models.Episode> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery("SELECT season,episode,title,ext,url FROM episodes"
                    + " WHERE profile=? AND series_id=? ORDER BY season,episode",
                    new String[]{profile, seriesId});
            while (c.moveToNext()) {
                Models.Episode e = new Models.Episode();
                e.season = c.getInt(0);
                e.episode = c.getInt(1);
                if (!c.isNull(2)) e.title = c.getString(2);
                if (!c.isNull(3)) e.ext = c.getString(3);
                if (!c.isNull(4)) e.id = c.getString(4);
                out.add(e);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    /**
     * WHERE clause shared by the page queries: profile, optional category list,
     * optional exclusion list and optional keyset cursor ({@code afterRowid} &lt; 0 = none).
     */
    private static String pageWhere(String profile, List<String> categories,
                                    List<String> excluded, long afterRowid, List<String> args) {
        StringBuilder where = new StringBuilder("profile=?");
        args.add(profile);
        if (afterRowid >= 0) {
            where.append(" AND rowid>?");
            args.add(String.valueOf(afterRowid));
        }
        if (categories != null && !categories.isEmpty()) {
            where.append(" AND category IN (");
            appendIds(where, categories, args);
            where.append(')');
        }
        if (excluded != null && !excluded.isEmpty()) {
            where.append(" AND (category IS NULL OR category NOT IN (");
            appendIds(where, excluded, args);
            where.append("))");
        }
        return where.toString();
    }

    /** SQLite before Android 12 takes at most 999 '?': a longer list is written into the statement. */
    private static void appendIds(StringBuilder where, List<String> ids, List<String> args) {
        if (ids.size() <= MAX_CATS) { where.append(inList(ids.size())); args.addAll(ids); return; }
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) where.append(',');
            android.database.DatabaseUtils.appendEscapedSQLString(where, ids.get(i));
        }
    }

    /** One channel by stream id; used when a manual match link must be resolved. */
    public synchronized Models.Channel liveById(String profile, String id) {
        if (id == null || id.isEmpty()) return null;
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery("SELECT " + COLS + ",rowid"
                            + " FROM live WHERE profile=? AND sid=? LIMIT 1",
                    new String[]{profile, id});
            if (c.moveToFirst()) {
                Models.Channel ch = new Models.Channel();
                ch.id = c.getString(0); ch.group = c.getString(1); ch.name = c.getString(2);
                ch.logo = c.getString(3); ch.epgId = c.getString(4); ch.num = c.getString(5);
                ch.archive = c.getInt(6) == 1; ch.url = c.getString(7);
                ch.row = c.getLong(8);
                return ch;
            }
        } catch (Exception ignored) {
        } finally { if (c != null) c.close(); }
        return null;
    }

    /** SQLite allows 999 bound parameters; larger category lists are filtered by the caller. */
    private static final int MAX_CATS = 400;

    private interface RowReader<T> { T read(Cursor c); }

    /**
     * Catalogue search. Every word must occur in the normalised name, in any order and also
     * inside words ("sport" finds "Eurosport"). Best first: the phrase as whole words, then as
     * a word start, then the shortest name. Runs on the (profile,nname,category) index alone
     * and reads only the winning rows. Not synchronized: uses the WAL read connections.
     */
    private <T> List<T> find(String table, String cols, String profile, String q,
                             int limit, java.util.Collection<String> cats,
                             Source.SearchProgress p, RowReader<T> reader) {
        List<T> out = new ArrayList<>();
        String needle = Util.normUncached(q);
        if (needle.isEmpty() || limit <= 0 || cancelled(p)) return out;
        if (cats != null && cats.isEmpty()) return out;
        java.util.LinkedHashSet<Long> ids = new java.util.LinkedHashSet<>();
        String name = normReady ? "nname" : "COALESCE(nname,lower(name))";
        if ("live".equals(table) && needle.matches("\\d{1,5}")) {
            // A number is also a channel number.
            collect(table, "hide=0 AND num=?", new String[]{needle}, name, needle, profile, limit, cats, ids);
        }
        String[] words = needle.split(" ");
        String shown = "live".equals(table) ? "hide=0 AND " : "";
        StringBuilder where = new StringBuilder(shown);
        String[] args = new String[words.length];
        for (int i = 0; i < words.length; i++) {
            if (i > 0) where.append(" AND ");
            // Words are letters and digits only, so LIKE needs no escaping.
            where.append(name).append(" LIKE ?");
            args[i] = "%" + words[i] + "%";
        }
        collect(table, where.toString(), args, name, needle, profile, limit, cats, ids);
        String compact = needle.replace(" ", "");
        if (ids.size() < 10 && compact.length() >= 3 && !cancelled(p)) {
            // "spiderman" = "Spider-Man", "tv4" = "TV 4".
            collect(table, shown + "replace(" + name + ",' ','') LIKE ?", new String[]{"%" + compact + "%"},
                    name, needle, profile, limit, cats, ids);
        }
        if (ids.isEmpty() || cancelled(p)) return out;
        StringBuilder in = new StringBuilder();
        int n = 0;
        for (long id : ids) {
            if (n++ >= limit) break;
            if (in.length() > 0) in.append(',');
            in.append(id);
        }
        java.util.Map<Long, T> rows = new java.util.HashMap<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery("SELECT " + cols + " FROM " + table
                    + " WHERE rowid IN (" + in + ")", null);
            int row = c.getColumnCount() - 1;   // rowid is always the last column
            while (c.moveToNext()) rows.put(c.getLong(row), reader.read(c));
        } finally { if (c != null) c.close(); }
        for (long id : ids) {
            T hit = rows.get(id);
            if (hit != null) out.add(hit);
        }
        return out;
    }

    private void collect(String table, String cond, String[] condArgs, String name, String needle,
                         String profile, int limit, java.util.Collection<String> cats,
                         java.util.LinkedHashSet<Long> ids) {
        List<String> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT rowid FROM ").append(table)
                .append(" WHERE profile=? AND ").append(cond);
        args.add(profile);
        for (String a : condArgs) args.add(a);
        if (cats != null && cats.size() <= MAX_CATS) {
            sql.append(" AND category IN (").append(inList(cats.size())).append(')');
            args.addAll(cats);
        }
        sql.append(" ORDER BY (' '||").append(name).append("||' ' LIKE ?) DESC, (' '||")
                .append(name).append(" LIKE ?) DESC, length(").append(name).append("), rowid LIMIT ")
                .append(limit);
        args.add("% " + needle + " %");
        args.add("% " + needle + "%");
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery(sql.toString(), args.toArray(new String[0]));
            while (c.moveToNext()) ids.add(c.getLong(0));
        } finally { if (c != null) c.close(); }
    }

    private static boolean cancelled(Source.SearchProgress p) {
        return p != null && p.cancelled();
    }

    private static final RowReader<Models.Channel> CHANNEL = new RowReader<Models.Channel>() {
        @Override public Models.Channel read(Cursor c) { return channelRow(c); }
    };
    private static final RowReader<Models.Movie> MOVIE = new RowReader<Models.Movie>() {
        @Override public Models.Movie read(Cursor c) { return movieRow(c); }
    };
    private static final RowReader<Models.Series> SERIES = new RowReader<Models.Series>() {
        @Override public Models.Series read(Cursor c) { return seriesRow(c); }
    };

    public List<Models.Channel> searchLive(String profile, String q, int limit,
                                           java.util.Collection<String> cats, Source.SearchProgress p) {
        return find("live", COLS + ",rowid",
                profile, q, limit, cats, p, CHANNEL);
    }

    public List<Models.Movie> searchMovies(String profile, String q, int limit,
                                           java.util.Collection<String> cats, Source.SearchProgress p) {
        return find("movies", "id,category,name,poster,ext,rating,released,rowid",
                profile, q, limit, cats, p, MOVIE);
    }

    public List<Models.Series> searchSeries(String profile, String q, int limit,
                                            java.util.Collection<String> cats, Source.SearchProgress p) {
        return find("series", "id,category,name,poster,plot,rating,rowid",
                profile, q, limit, cats, p, SERIES);
    }

    /* ---------------- normalized name column (nname) ---------------- */

    /** Step the number when Util.normUncached changes: non-ASCII names are then normalised again. */
    private static final String NORM_MARK = "nname2";
    /** True once every row has nname (new database, or the backfill finished). */
    private volatile boolean normReady;
    private final java.util.concurrent.atomic.AtomicBoolean backfillStarted =
            new java.util.concurrent.atomic.AtomicBoolean();

    private static boolean hasColumn(SQLiteDatabase db, String table, String col) {
        Cursor c = null;
        try {
            c = db.rawQuery("PRAGMA table_info(" + table + ")", null);
            while (c.moveToNext()) if (col.equals(c.getString(1))) return true;
        } catch (Exception ignored) {
        } finally { if (c != null) c.close(); }
        return false;
    }

    private static void markNormDone(SQLiteDatabase db) {
        ContentValues v = new ContentValues();
        v.put("profile", "_meta");
        v.put("type", NORM_MARK);
        v.put("updated", System.currentTimeMillis());
        db.insertWithOnConflict("sync_state", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /**
     * Fills nname for rows written before schema v4: once, on a low-priority thread, in
     * small transactions (never blocks app start or an import for long), pauses while an
     * import runs. Searches use the slower Java path until it is done.
     */
    private void startNormBackfill() {
        if (!backfillStarted.compareAndSet(false, true)) return;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                // onOpen runs once per process: a failure (locked DB) is retried here,
                // a few times with a growing pause. The backfill resumes (nname IS NULL).
                for (int attempt = 0; attempt < 5 && !normReady; attempt++) {
                    try {
                        Thread.sleep(attempt == 0 ? 4000 : 30000L * attempt);   // let the app start first
                        SQLiteDatabase db = getWritableDatabase();
                        Cursor f = null;
                        try {
                            f = db.rawQuery("SELECT 1 FROM sync_state WHERE profile='_meta' AND type='" + NORM_MARK + "'", null);
                            if (f.moveToFirst()) { normReady = true; continue; }
                        } finally { if (f != null) f.close(); }
                        while (importBusy()) Thread.sleep(2000);
                        for (String table : new String[]{"live", "movies", "series"}) {
                            db.execSQL("UPDATE " + table + " SET nname=NULL WHERE name GLOB '*[^ -~]*'");
                            backfill(db, table);
                            db.execSQL("DROP TABLE IF EXISTS " + table + "_fts");   // before 1.9.1
                        }
                        createNameIndexes(db);
                        markNormDone(db);
                        normReady = true;
                    } catch (InterruptedException e) {
                        break;
                    } catch (Throwable ignored) {
                        // retried after the pause
                    }
                }
                try { backfillSort(); } catch (Throwable ignored) {}   // tried again at the next start
                if (!normReady) backfillStarted.set(false);   // retried on the next open
            }
        }, "nname-backfill");
        t.setDaemon(true);
        t.start();
    }

    private void backfillSort() throws InterruptedException {
        SQLiteDatabase db = getWritableDatabase();
        for (String table : new String[]{"movies", "series"}) {
            while (true) {
                while (importBusy()) Thread.sleep(2000);
                List<Object[]> rows = new ArrayList<>();
                Cursor c = null;
                try {
                    c = db.rawQuery("SELECT rowid,name,rating FROM " + table + " WHERE score IS NULL LIMIT 1000", null);
                    while (c.moveToNext()) {
                        rows.add(new Object[]{VodFilter.score(c.getString(2)), VodFilter.released("", c.getString(1)), c.getLong(0)});
                    }
                } finally { if (c != null) c.close(); }
                if (rows.isEmpty()) break;
                db.beginTransaction();
                try {
                    for (Object[] r : rows) db.execSQL("UPDATE " + table + " SET score=?, released=? WHERE rowid=?", r);
                    db.setTransactionSuccessful();
                } finally { db.endTransaction(); }
                Thread.sleep(15);
            }
        }
    }

    private void backfill(SQLiteDatabase db, String table) throws InterruptedException {
        long last = -1;
        while (true) {
            while (importBusy()) Thread.sleep(2000);
            List<long[]> ids = new ArrayList<>();
            List<String> names = new ArrayList<>();
            Cursor c = null;
            try {
                c = db.rawQuery("SELECT rowid,name FROM " + table
                        + " WHERE rowid>? AND nname IS NULL ORDER BY rowid LIMIT 1000",
                        new String[]{String.valueOf(last)});
                while (c.moveToNext()) {
                    ids.add(new long[]{c.getLong(0)});
                    names.add(c.isNull(1) ? "" : c.getString(1));
                }
            } finally { if (c != null) c.close(); }
            if (ids.isEmpty()) return;
            db.beginTransaction();
            try {
                android.database.sqlite.SQLiteStatement st =
                        db.compileStatement("UPDATE " + table + " SET nname=? WHERE rowid=?");
                for (int i = 0; i < ids.size(); i++) {
                    st.bindString(1, Util.normUncached(names.get(i)));
                    st.bindLong(2, ids.get(i)[0]);
                    st.executeUpdateDelete();
                }
                st.close();
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            last = ids.get(ids.size() - 1)[0];
            Thread.sleep(15);   // give readers/writers room between batches
        }
    }

    public synchronized List<Models.Channel> live(String profile, String category) {
        return livePage(profile, category, 0, 0);
    }

    public synchronized List<Models.Channel> livePage(String profile, String category,
                                                       int limit, int offset) {
        return livePageIn(profile, category == null || category.isEmpty()
                ? null : java.util.Collections.singletonList(category), limit, offset);
    }

    /** Page of channels limited to any of the given categories (null = all). */
    public synchronized List<Models.Channel> livePageIn(String profile, List<String> categories,
                                                        int limit, int offset) {
        return livePageIn(profile, categories, null, limit, offset);
    }

    /**
     * Page of channels in any of {@code categories} (null = all) and in none of
     * {@code excluded} (null/empty = no exclusion; rows without category are kept).
     * OFFSET based: gets slower the deeper the page - prefer livePageAfter.
     */
    public synchronized List<Models.Channel> livePageIn(String profile, List<String> categories,
                                                        List<String> excluded,
                                                        int limit, int offset) {
        return livePageCore(profile, categories, excluded, -1, limit, offset);
    }

    /** Keyset page: the next {@code limit} channels with rowid &gt; {@code afterRowid} (use 0 for the first). */
    public synchronized List<Models.Channel> livePageAfter(String profile, List<String> categories,
                                                           List<String> excluded,
                                                           long afterRowid, int limit) {
        return livePageCore(profile, categories, excluded, Math.max(0, afterRowid), limit, 0);
    }

    /** A channel as it is shown: with its cleaned name when there is one. */
    private static final String COLS = "sid,category,COALESCE(clean,name),logo,epg,num,archive,url";

    private List<Models.Channel> livePageCore(String profile, List<String> categories,
                                              List<String> excluded, long afterRowid,
                                              int limit, int offset) {
        return livePageCore(profile, categories, excluded, afterRowid, limit, offset, false);
    }

    /** all: also the rows Tidy left out, and the names as they came. */
    private List<Models.Channel> livePageCore(String profile, List<String> categories,
                                              List<String> excluded, long afterRowid,
                                              int limit, int offset, boolean all) {
        List<Models.Channel> out = new ArrayList<>();
        Cursor c = null;
        try {
            List<String> args = new ArrayList<>();
            String where = pageWhere(profile, categories, excluded, afterRowid, args)
                    + (all ? "" : " AND hide=0");
            String lim = limit > 0 ? (offset > 0 ? offset + "," + limit : String.valueOf(limit)) : null;
            c = getReadableDatabase().query("live",
                    new String[]{"sid", "category", all ? "name" : "COALESCE(clean,name)", "logo", "epg", "num",
                            "archive", "url", "rowid"},
                    where, args.toArray(new String[0]), null, null, "rowid ASC", lim);
            while (c.moveToNext()) out.add(channelRow(c));
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    /**
     * The channel after (direction &gt; 0) or before (direction &lt; 0) the given one in
     * rowid order, optionally limited to one category; wraps around at the ends.
     * Lets the player zap without holding the channel list in memory.
     */
    public synchronized Models.Channel liveNeighbor(String profile, String category,
                                                    String channelId, int direction) {
        boolean next = direction >= 0;
        boolean cat = category != null && !category.isEmpty();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            long rid = -1;
            c = db.rawQuery("SELECT rowid FROM live WHERE profile=? AND sid=?",
                    new String[]{profile, channelId});
            if (c.moveToFirst()) rid = c.getLong(0);
            c.close();
            c = null;
            if (rid < 0) return null;
            for (int pass = 0; pass < 2; pass++) {
                StringBuilder q = new StringBuilder("SELECT " + COLS
                        + " FROM live WHERE profile=?");
                List<String> args = new ArrayList<>();
                args.add(profile);
                q.append(" AND hide=0");
                if (cat) { q.append(" AND category=?"); args.add(category); }
                if (pass == 0) {
                    q.append(next ? " AND rowid>?" : " AND rowid<?");
                    args.add(String.valueOf(rid));
                }
                q.append(next ? " ORDER BY rowid ASC LIMIT 1" : " ORDER BY rowid DESC LIMIT 1");
                c = db.rawQuery(q.toString(), args.toArray(new String[0]));
                if (c.moveToFirst()) {
                    Models.Channel ch = new Models.Channel();
                    ch.id = c.getString(0);
                    ch.group = c.getString(1);
                    ch.name = c.getString(2);
                    ch.logo = c.getString(3);
                    ch.epgId = c.getString(4);
                    ch.num = c.getString(5);
                    ch.archive = c.getInt(6) == 1;
                    ch.url = c.getString(7);
                    return ch;
                }
                c.close();
                c = null;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    /**
     * Streams (stream id, category) of every channel without building Channel
     * objects. Reads in rowid slices and releases the lock between slices so
     * page loads in the UI are never blocked for long. Memory stays constant.
     */
    /** All channels (null = every group), in rowid slices. For background matching. */
    public void eachLive(String profile, List<String> categories, Source.EachChannel visitor) {
        long last = -1;
        while (true) {
            List<Models.Channel> part = livePageCore(profile, categories, null, Math.max(0, last), 2000, 0, true);
            for (Models.Channel ch : part) visitor.visit(ch);
            if (part.size() < 2000) return;
            last = part.get(part.size() - 1).row;
        }
    }

    /**
     * Puts a channel right after (or before) another one. Only rows of {@code groups} (null = all) change
     * row numbers, so everything that reads in row order - pages, zapping - follows. False when a channel is gone.
     */
    public boolean moveLive(String profile, List<String> groups, String id, String anchor, boolean after) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long a = rowOf(db, profile, id), b = rowOf(db, profile, anchor);
            if (a < 0 || b < 0 || a == b) return false;
            List<Long> rows = rowsBetween(db, profile, groups, a, b);
            // The provider has moved one of them to another group since.
            if (!rows.contains(a) || !rows.contains(b)) rows = rowsBetween(db, profile, null, a, b);
            android.database.sqlite.SQLiteStatement up = db.compileStatement("UPDATE live SET rowid=? WHERE rowid=?");
            try {
                for (long[] s : RowMove.steps(rows, a < b, after)) {
                    up.bindLong(1, s[1]);
                    up.bindLong(2, s[0]);
                    up.executeUpdateDelete();
                }
            } finally { up.close(); }
            db.setTransactionSuccessful();
            return true;
        } finally { db.endTransaction(); }
    }

    private static long rowOf(SQLiteDatabase db, String profile, String id) {
        Cursor c = db.rawQuery("SELECT rowid FROM live WHERE profile=? AND sid=?", new String[]{profile, id});
        try { return c.moveToFirst() ? c.getLong(0) : -1; } finally { c.close(); }
    }

    private static List<Long> rowsBetween(SQLiteDatabase db, String profile, List<String> groups, long a, long b) {
        List<String> args = new ArrayList<>();
        String where = pageWhere(profile, groups, null, Math.min(a, b) - 1, args) + " AND rowid<=?";
        args.add(String.valueOf(Math.max(a, b)));
        List<Long> out = new ArrayList<>();
        Cursor c = db.query("live", new String[]{"rowid"}, where, args.toArray(new String[0]), null, null, "rowid ASC");
        try { while (c.moveToNext()) out.add(c.getLong(0)); } finally { c.close(); }
        return out;
    }

    /** After an import: the viewer's own order, one move at a time. */
    void applyMoves(String profile, List<Store.Move> moves) {
        try {
            for (Store.Move m : moves) moveLive(profile, m.groups, m.id, m.anchor, m.after);
        } catch (Exception e) { com.npiptv.app.App.logError("channel order", e); }   // the list works without it
    }

    /** Cleans the stored list, or shows it as it came when the setting is off. True when rows changed. */
    boolean tidy(String profile, List<Models.Category> cats) {
        Store store = Store.get(com.npiptv.app.App.get());
        if (!store.tidyList()) return untidy(profile);
        java.util.Map<String, String> lands = new java.util.HashMap<>();
        for (Models.Category cat : cats) {
            String code = VodFilter.region(cat.name);
            if (!VodFilter.OTHER.equals(code)) lands.put(cat.id, code);
        }
        HealthTest health = HealthTest.get(com.npiptv.app.App.get());
        java.util.Set<String> dead = health.brokenIds();
        // Most of them down at once is a bad connection or a full account, not dead channels.
        if (dead.size() * 2 > health.counts().total()) dead.clear();
        return tidy(profile, lands, dead, Epg.get(com.npiptv.app.App.get()).icons());
    }

    private void tidyInput(String profile, List<Tidy.Row> rows) {
        Cursor c = getWritableDatabase().rawQuery("SELECT rowid,sid,name,category,logo,epg,archive,clean,hide"
                + " FROM live WHERE profile=? ORDER BY rowid", new String[]{profile});
        try {
            while (c.moveToNext()) {
                Tidy.Row r = new Tidy.Row();
                r.id = c.getLong(0); r.sid = c.getString(1); r.name = text(c, 2); r.group = text(c, 3);
                r.logo = text(c, 4); r.epg = text(c, 5); r.archive = c.getInt(6) == 1;
                r.clean = c.getString(7); r.hide = c.getInt(8);
                rows.add(r);
            }
        } finally { c.close(); }
    }

    private static String text(Cursor c, int i) { String s = c.getString(i); return s == null ? "" : s; }

    private boolean tidy(String profile, java.util.Map<String, String> lands, java.util.Set<String> dead,
                 java.util.Map<String, String> icons) {
        SQLiteDatabase db = getWritableDatabase();
        boolean changed = false;
        db.beginTransaction();   // around the reading too: an import must not replace the rows meanwhile
        try {
            List<Tidy.Row> rows = new ArrayList<>();
            tidyInput(profile, rows);
            String[] before = new String[rows.size()];
            for (int i = 0; i < before.length; i++) before[i] = state(rows.get(i));
            Tidy.run(rows, lands, dead, icons);
            android.database.sqlite.SQLiteStatement up = db.compileStatement(
                    "UPDATE live SET clean=?,hide=?,logo=?,epg=? WHERE rowid=?");
            for (int i = 0; i < before.length; i++) {
                Tidy.Row r = rows.get(i);
                if (state(r).equals(before[i])) continue;
                changed = true;
                if (r.clean.equals(r.name)) up.bindNull(1); else up.bindString(1, r.clean);
                up.bindLong(2, r.hide); up.bindString(3, r.logo);
                up.bindString(4, r.epg); up.bindLong(5, r.id);
                up.executeUpdateDelete();
            }
            up.close();
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        return changed;
    }

    /** A name that needs no cleaning counts as untouched, so most rows of a tidy list are never written. */
    private static String state(Tidy.Row r) { return (r.name.equals(r.clean) ? null : r.clean) + "|" + r.hide + "|" + r.logo + "|" + r.epg; }

    private boolean untidy(String profile) {
        ContentValues v = new ContentValues();
        v.putNull("clean");
        v.put("hide", 0);
        return getWritableDatabase().update("live", v, "profile=? AND (clean IS NOT NULL OR hide<>0)",
                new String[]{profile}) > 0;
    }

    /** {cleaned names, duplicates, dead, headings}. */
    public int[] tidyStats(String profile) {
        int[] n = new int[4];
        Cursor c = getReadableDatabase().rawQuery("SELECT SUM(clean IS NOT NULL AND clean<>name),SUM(hide=1),SUM(hide=2),SUM(hide=3)"
                + " FROM live WHERE profile=?", new String[]{profile});
        try { if (c.moveToFirst()) for (int i = 0; i < 4; i++) n[i] = c.getInt(i); } finally { c.close(); }
        return n;
    }

    public void scanLive(String profile, Source.ChannelVisitor visitor) {
        final int slice = 4000;
        long last = -1;
        while (true) {
            List<String[]> rows = new ArrayList<>(slice);
            long max = last;
            synchronized (this) {
                Cursor c = null;
                try {
                    c = getReadableDatabase().query("live",
                            new String[]{"rowid", "sid", "category"},
                            "profile=? AND rowid>?", new String[]{profile, String.valueOf(last)},
                            null, null, "rowid ASC", String.valueOf(slice));
                    while (c.moveToNext()) {
                        max = c.getLong(0);
                        rows.add(new String[]{c.getString(1), c.getString(2)});
                    }
                } catch (Exception e) {
                    return;
                } finally {
                    if (c != null) c.close();
                }
            }
            for (String[] r : rows) visitor.visit(r[0], r[1]);
            if (rows.size() < slice) return;
            last = max;
        }
    }

    public synchronized List<Models.Movie> movies(String profile, String category) {
        return moviesPage(profile, category, 0, 0);
    }

    public synchronized List<Models.Movie> moviesPage(String profile, String category,
                                                      int limit, int offset) {
        return moviesPageIn(profile, category == null || category.isEmpty()
                ? null : java.util.Collections.singletonList(category), limit, offset);
    }

    /** Page of movies limited to any of the given categories (null = all). OFFSET based. */
    public synchronized List<Models.Movie> moviesPageIn(String profile, List<String> categories,
                                                        int limit, int offset) {
        return moviesPageCore(profile, categories, -1, VodFilter.DEFAULT, limit, offset);
    }

    /** Keyset page: the next {@code limit} movies with rowid &gt; {@code afterRowid}. */
    public synchronized List<Models.Movie> moviesPageAfter(String profile, List<String> categories,
                                                           long afterRowid, int limit) {
        return moviesPageCore(profile, categories, Math.max(0, afterRowid), VodFilter.DEFAULT, limit, 0);
    }

    /** Ties end on id, not rowid: a refresh gives every row a new rowid. */
    private static String order(int sort) {
        return sort == VodFilter.RATING ? "score DESC, released DESC, id"
                : sort == VodFilter.YEAR ? "released DESC, score DESC, id" : "rowid ASC";
    }

    /** Best rated or newest first within {@code categories} (null = all). */
    public synchronized List<Models.Movie> moviesSorted(String profile, List<String> categories,
                                                        int sort, int limit, int offset) {
        return moviesPageCore(profile, categories, -1, sort, limit, offset);
    }

    public synchronized List<Models.Series> seriesSorted(String profile, List<String> categories,
                                                         int sort, int limit, int offset) {
        return seriesPageCore(profile, categories, -1, sort, limit, offset);
    }

    private List<Models.Movie> moviesPageCore(String profile, List<String> categories,
                                              long afterRowid, int sort, int limit, int offset) {
        List<Models.Movie> out = new ArrayList<>();
        Cursor c = null;
        try {
            List<String> args = new ArrayList<>();
            String where = pageWhere(profile, categories, null, afterRowid, args);
            String lim = limit > 0 ? (offset > 0 ? offset + "," + limit : String.valueOf(limit)) : null;
            c = getReadableDatabase().query("movies",
                    new String[]{"id", "category", "name", "poster", "ext", "rating", "released", "rowid"},
                    where, args.toArray(new String[0]), null, null, order(sort), lim);
            while (c.moveToNext()) out.add(movieRow(c));
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    public synchronized List<Models.Series> series(String profile, String category) {
        return seriesPage(profile, category, 0, 0);
    }

    public synchronized List<Models.Series> seriesPage(String profile, String category,
                                                       int limit, int offset) {
        return seriesPageIn(profile, category == null || category.isEmpty()
                ? null : java.util.Collections.singletonList(category), limit, offset);
    }

    /** Page of series limited to any of the given categories (null = all). OFFSET based. */
    public synchronized List<Models.Series> seriesPageIn(String profile, List<String> categories,
                                                         int limit, int offset) {
        return seriesPageCore(profile, categories, -1, VodFilter.DEFAULT, limit, offset);
    }

    /** Keyset page: the next {@code limit} series with rowid &gt; {@code afterRowid}. */
    public synchronized List<Models.Series> seriesPageAfter(String profile, List<String> categories,
                                                            long afterRowid, int limit) {
        return seriesPageCore(profile, categories, Math.max(0, afterRowid), VodFilter.DEFAULT, limit, 0);
    }

    private List<Models.Series> seriesPageCore(String profile, List<String> categories,
                                               long afterRowid, int sort, int limit, int offset) {
        List<Models.Series> out = new ArrayList<>();
        Cursor c = null;
        try {
            List<String> args = new ArrayList<>();
            String where = pageWhere(profile, categories, null, afterRowid, args);
            String lim = limit > 0 ? (offset > 0 ? offset + "," + limit : String.valueOf(limit)) : null;
            c = getReadableDatabase().query("series",
                    new String[]{"id", "category", "name", "poster", "plot", "rating", "rowid"},
                    where, args.toArray(new String[0]), null, null, order(sort), lim);
            while (c.moveToNext()) out.add(seriesRow(c));
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    /* ---------------- lookups by id (favourites, health) ---------------- */

    /** Max ids per IN (...) query (SQLite's variable limit is far higher; this keeps statements small). */
    public static final int ID_CHUNK = 300;

    private static String inList(int n) {
        StringBuilder sb = new StringBuilder(n * 2);
        for (int i = 0; i < n; i++) { if (i > 0) sb.append(','); sb.append('?'); }
        return sb.toString();
    }

    private static Models.Channel channelRow(Cursor c) {
        Models.Channel ch = new Models.Channel();
        ch.id = c.getString(0);
        ch.group = c.getString(1);
        ch.name = c.getString(2);
        ch.logo = c.getString(3);
        ch.epgId = c.getString(4);
        ch.num = c.getString(5);
        ch.archive = c.getInt(6) == 1;
        ch.url = c.getString(7);
        if (c.getColumnCount() > 8) ch.row = c.getLong(8);
        return ch;
    }

    private static Models.Movie movieRow(Cursor c) {
        Models.Movie m = new Models.Movie();
        m.id = c.getString(0);
        m.group = c.getString(1);
        m.name = c.getString(2);
        m.poster = c.getString(3);
        m.ext = c.getString(4);
        m.rating = c.getString(5);
        m.when = c.getInt(6);
        m.row = c.getLong(7);
        return m;
    }

    private static Models.Series seriesRow(Cursor c) {
        Models.Series s = new Models.Series();
        s.id = c.getString(0);
        s.group = c.getString(1);
        s.name = c.getString(2);
        s.poster = c.getString(3);
        s.plot = c.getString(4);
        s.rating = c.getString(5);
        if (c.getColumnCount() > 6) s.row = c.getLong(6);
        return s;
    }

    /** Channels with the given stream ids, in the order of {@code ids} (unknown ids are skipped). */
    public List<Models.Channel> liveByIds(String profile, List<String> ids) {
        java.util.Map<String, Models.Channel> found = new java.util.HashMap<>();
        for (int from = 0; from < ids.size(); from += ID_CHUNK) {
            List<String> part = ids.subList(from, Math.min(ids.size(), from + ID_CHUNK));
            synchronized (this) {
                Cursor c = null;
                try {
                    String[] args = new String[part.size() + 1];
                    args[0] = profile;
                    for (int i = 0; i < part.size(); i++) args[i + 1] = part.get(i);
                    c = getReadableDatabase().rawQuery(
                            "SELECT " + COLS + ",rowid FROM live"
                                    + " WHERE profile=? AND sid IN (" + inList(part.size()) + ") ORDER BY rowid", args);
                    while (c.moveToNext()) {
                        Models.Channel ch = channelRow(c);
                        if (!found.containsKey(ch.id)) found.put(ch.id, ch);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.close();
                }
            }
        }
        List<Models.Channel> out = new ArrayList<>(found.size());
        for (String id : ids) { Models.Channel ch = found.get(id); if (ch != null) out.add(ch); }
        return out;
    }

    /** Movies with the given ids, in the order of {@code ids}. */
    public List<Models.Movie> moviesByIds(String profile, List<String> ids) {
        java.util.Map<String, Models.Movie> found = new java.util.HashMap<>();
        for (int from = 0; from < ids.size(); from += ID_CHUNK) {
            List<String> part = ids.subList(from, Math.min(ids.size(), from + ID_CHUNK));
            synchronized (this) {
                Cursor c = null;
                try {
                    String[] args = new String[part.size() + 1];
                    args[0] = profile;
                    for (int i = 0; i < part.size(); i++) args[i + 1] = part.get(i);
                    c = getReadableDatabase().rawQuery(
                            "SELECT id,category,name,poster,ext,rating,released,rowid FROM movies"
                                    + " WHERE profile=? AND id IN (" + inList(part.size()) + ") ORDER BY rowid", args);
                    while (c.moveToNext()) {
                        Models.Movie m = movieRow(c);
                        if (!found.containsKey(m.id)) found.put(m.id, m);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.close();
                }
            }
        }
        List<Models.Movie> out = new ArrayList<>(found.size());
        for (String id : ids) { Models.Movie m = found.get(id); if (m != null) out.add(m); }
        return out;
    }

    /** Series with the given ids, in the order of {@code ids}. */
    public List<Models.Series> seriesByIds(String profile, List<String> ids) {
        java.util.Map<String, Models.Series> found = new java.util.HashMap<>();
        for (int from = 0; from < ids.size(); from += ID_CHUNK) {
            List<String> part = ids.subList(from, Math.min(ids.size(), from + ID_CHUNK));
            synchronized (this) {
                Cursor c = null;
                try {
                    String[] args = new String[part.size() + 1];
                    args[0] = profile;
                    for (int i = 0; i < part.size(); i++) args[i + 1] = part.get(i);
                    c = getReadableDatabase().rawQuery(
                            "SELECT id,category,name,poster,plot,rating,rowid FROM series"
                                    + " WHERE profile=? AND id IN (" + inList(part.size()) + ") ORDER BY rowid", args);
                    while (c.moveToNext()) {
                        Models.Series s = seriesRow(c);
                        if (!found.containsKey(s.id)) found.put(s.id, s);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.close();
                }
            }
        }
        List<Models.Series> out = new ArrayList<>(found.size());
        for (String id : ids) { Models.Series s = found.get(id); if (s != null) out.add(s); }
        return out;
    }
}
