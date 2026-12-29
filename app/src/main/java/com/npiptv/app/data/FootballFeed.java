package com.npiptv.app.data;

import com.npiptv.app.Lang;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Daily football fixtures and top events from tvmatchen.nu.
 * Cached per date/timezone with a short TTL so results/status stay fresh.
 */
public final class FootballFeed {
    private static FootballFeed instance;

    public static final class Match {
        public long fixtureId;
        /** tvmatchen sportId (see {@link Sport#fromFeedId}). */
        public int sportId;
        public String title = "";
        public String league = "";
        public String home = "";
        public String away = "";
        public String status = "";
        public long start;
        public long end;
        public String timeLabel = "";
        public int topPrio = -1;
        public String topTitle = "";
        public String topExcerpt = "";
        public final List<String> broadcasters = new ArrayList<>();
        public String broadcasterLabel = "";
        public int homeScore = -1;
        public int awayScore = -1;
        public boolean women;
        /** Empty = tvmatchen.nu; otherwise the backup source (e.g. "ESPN"). */
        public String source = "";

        /** Stable key used by manual match -> channel bindings. */
        public String key() {
            if (fixtureId > 0) return "f" + fixtureId;
            return Util.norm(title) + "|" + (start / 60000L);
        }
    }

    public static final class Feed {
        /** Day of the fixtures; later than {@link #asked} when nothing is left today. */
        public String date = "";
        /** The day the feed was fetched for. */
        public String asked = "";
        public int sportId = 1;
        public long fetchedAt;
        /** Matches in the source before finish-time filtering. */
        public int rawCount;
        public final List<Match> matches = new ArrayList<>();

        public boolean isToday() { return date.equals(dayKey()); }

        public boolean isCurrent() {
            return asked.equals(dayKey()) && System.currentTimeMillis() - fetchedAt < TTL;
        }

        /**
         * Copy without matches that are over. The guide must never list
         * yesterday's results as if they were on now; a short grace keeps a
         * match visible through extra time.
         */
        public Feed liveOnly() {
            long now = System.currentTimeMillis();
            Feed f = new Feed();
            f.date = date;
            f.asked = asked;
            f.sportId = sportId;
            f.fetchedAt = fetchedAt;
            f.rawCount = rawCount > 0 ? rawCount : matches.size();
            for (Match m : matches) {
                if (m.end > 0) {
                    if (m.end + 30 * 60000L > now) f.matches.add(m);
                } else if (m.start > now - 60 * 60000L) {
                    f.matches.add(m);
                }
            }
            return f;
        }

        /** Copy without women's fixtures when they are switched off. */
        public Feed filtered(boolean includeWomen) {
            if (includeWomen) return this;
            Feed f = new Feed();
            f.date = date;
            f.asked = asked;
            f.sportId = sportId;
            f.fetchedAt = fetchedAt;
            for (Match m : matches) if (!m.women) f.matches.add(m);
            return f;
        }
    }

    public interface Callback { void done(Feed feed); }

    private static final long TTL = 5 * 60 * 1000L;
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    private final Context app;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.Map<Integer, Feed> memory = new HashMap<>();
    /** Sports being loaded, with everyone waiting for the answer. */
    private final java.util.Map<Integer, List<Callback>> loading = new HashMap<>();

    private FootballFeed(Context c) { app = c.getApplicationContext(); }

    public static synchronized FootballFeed get(Context c) {
        if (instance == null) instance = new FootballFeed(c);
        return instance;
    }

    public synchronized Feed cached() { return memory.get(1); }

    public static String dayKey() { return dayKey(0); }

    public static String dayKey(int dayOffset) {
        Calendar cal = Calendar.getInstance();
        if (cal.get(Calendar.HOUR_OF_DAY) < 5) cal.add(Calendar.DAY_OF_YEAR, -1);
        if (dayOffset != 0) cal.add(Calendar.DAY_OF_YEAR, dayOffset);
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.getTime());
    }

    public void load(final Callback cb) { load(1, cb); }

    public void load(final int sportId, final Callback cb) {
        final String date = dayKey();
        synchronized (this) {
            final Feed cached = memory.get(sportId);
            if (cached != null && cached.isCurrent()) {
                if (cb != null) main.post(new Runnable() {
                    @Override public void run() { cb.done(cached); }
                });
                return;
            }
            List<Callback> waiting = loading.get(sportId);
            if (waiting != null) {
                if (cb != null) waiting.add(cb);
                return;
            }
            waiting = new ArrayList<>();
            if (cb != null) waiting.add(cb);
            loading.put(sportId, waiting);
        }
        pool.execute(new Runnable() {
            @Override public void run() {
                Feed f = null;
                try {
                    f = day(sportId, date, 0);
                    // Nothing left today: show the next day that has matches.
                    for (int ahead = 1; ahead <= 3 && f != null && f.liveOnly().matches.isEmpty(); ahead++) {
                        Feed later = day(sportId, dayKey(ahead), ahead);
                        if (later == null) break;
                        if (!later.matches.isEmpty()) f = later;
                    }
                    if (f != null) {
                        f.asked = date;
                        f.fetchedAt = System.currentTimeMillis();
                    }
                } catch (Throwable ignored) {}
                final Feed result = f;
                final List<Callback> waiting;
                synchronized (FootballFeed.this) {
                    if (f != null) memory.put(sportId, f);
                    waiting = loading.remove(sportId);
                }
                main.post(new Runnable() {
                    @Override public void run() {
                        if (waiting != null) for (Callback one : waiting) one.done(result);
                    }
                });
            }
        });
    }

    /** Fixtures of one day from the disk cache or the network; null when neither works. */
    private Feed day(int sportId, String date, int ahead) {
        File cache = cacheFile(date, sportId);
        long age = System.currentTimeMillis() - cache.lastModified();
        Feed f = null;
        if (cache.exists() && age < (ahead == 0 ? TTL : 60 * 60 * 1000L)) f = parse(read(cache), date, sportId);
        if (f != null) return f;
        try {
            String tz = URLEncoder.encode(TimeZone.getDefault().getID(), "UTF-8");
            String raw = Http.get("https://www.tvmatchen.nu/api/fixtures/bydate?day=" + date
                    + "&dayBreakHour=5&tz=" + tz + "&sportId=" + sportId, 12000);
            if (raw != null && raw.trim().startsWith("[")) {
                f = parse(raw, date, sportId);
                if (f != null) write(cache, raw);
            }
        } catch (Exception ignored) {}
        return f == null && cache.exists() ? parse(read(cache), date, sportId) : f;
    }

    private java.util.List<FootballFeed.Match> snapshot;
    private String snapshotDay = "";

    /**
     * Matches whose teams/league/title match the query. Disk only - never waits
     * on the network, so global search stays instant. Feeds the Sport guide has
     * already loaded are used first, then the saved day files for the other
     * sports.
     */
    public java.util.List<Match> searchMatches(String query, int limit) {
        java.util.List<Match> out = new java.util.ArrayList<>();
        String q = Util.norm(query);
        if (q.isEmpty()) return out;
        String[] words = q.split(" ");
        for (Match m : snapshot()) {
            String hay = Util.norm(m.title + " " + m.home + " " + m.away + " "
                    + m.league + " " + m.broadcasterLabel);
            boolean all = true;
            for (String w : words) {
                if (w.length() < 2) continue;
                if (!hay.contains(w)) { all = false; break; }
            }
            if (!all) continue;
            out.add(m);
            if (out.size() >= limit) break;
        }
        return out;
    }

    private synchronized java.util.List<Match> snapshot() {
        String day = dayKey();
        if (day.equals(snapshotDay) && snapshot != null
                && System.currentTimeMillis() - snapshotAt < 120000L) {
            return snapshot;
        }
        java.util.List<Match> all = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Feed f : memory.values()) addToSnapshot(f, all, seen);
        int[] ids = {1, 2, 4, 5, 6, 7, 8, 12, 13, 14, 15, 16, 17, 18, 19,
                28, 29, 31, 32, 35, 36, 37};
        for (int id : ids) {
            if (memory.containsKey(id)) continue;
            File cache = cacheFile(day, id);
            if (!cache.exists()) continue;
            Feed f = parse(read(cache), day, id);
            if (f != null) addToSnapshot(f, all, seen);
        }
        java.util.Collections.sort(all, new java.util.Comparator<Match>() {
            @Override public int compare(Match a, Match b) {
                if (a.start < b.start) return -1;
                if (a.start > b.start) return 1;
                return 0;
            }
        });
        snapshot = all;
        snapshotDay = day;
        snapshotAt = System.currentTimeMillis();
        // Nothing cached yet: fetch today's fixtures quietly for the next search.
        if (!memory.containsKey(1)) load(1, null);
        return snapshot;
    }

    private long snapshotAt;

    private static void addToSnapshot(Feed f, java.util.List<Match> out,
                                      java.util.Set<String> seen) {
        if (f == null) return;
        for (Match m : f.matches) {
            if (!seen.add(m.key())) continue;
            if (m.end > 0 && m.end < System.currentTimeMillis() - 3 * 60 * 60 * 1000L) continue;
            out.add(m);
        }
    }

    private File cacheFile(String date, int sportId) {
        String tz = TimeZone.getDefault().getID().replace('/', '_');
        return new File(app.getCacheDir(), "football_" + date + "_" + tz + "_" + sportId + ".json");
    }

    private static String read(File f) {
        try {
            byte[] data = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            int off = 0, n;
            while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
            in.close();
            return new String(data, "UTF-8");
        } catch (Exception e) { return ""; }
    }

    private static void write(File f, String raw) {
        try {
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(raw.getBytes("UTF-8"));
            out.close();
            if (f.exists() && !f.delete()) { /* overwrite below */ }
            if (!tmp.renameTo(f)) {
                FileOutputStream fallback = new FileOutputStream(f);
                FileInputStream in = new FileInputStream(tmp);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) fallback.write(buf, 0, n);
                in.close();
                fallback.close();
                tmp.delete();
            }
        } catch (Exception ignored) {}
    }

    private static Feed parse(String raw, String date, int sportId) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            JSONArray days = new JSONArray(raw);
            Feed feed = new Feed();
            feed.date = date;
            feed.sportId = sportId;
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int d = 0; d < days.length(); d++) {
                JSONObject day = days.optJSONObject(d);
                if (day == null) continue;
                // tvmatchen splits a day into oldFixtures (played/started) and
                // newFixtures (to come). Both belong to the day; missing the old
                // ones left the Sport guide empty every evening.
                JSONArray oldOnes = day.optJSONArray("oldFixtures");
                if (oldOnes != null) addFixtures(oldOnes, feed, seen);
                JSONArray newOnes = day.optJSONArray("newFixtures");
                if (newOnes != null) addFixtures(newOnes, feed, seen);
                // Older payloads: a flat list of fixtures.
                if (oldOnes == null && newOnes == null
                        && day.has("fixture_id")) {
                    JSONArray one = new JSONArray();
                    one.put(day);
                    addFixtures(one, feed, seen);
                }
            }
            feed.rawCount = feed.matches.size();
            return feed;
        } catch (Exception e) {
            return null;
        }
    }

    private static void addFixtures(JSONArray fixtures, Feed feed,
                                    java.util.Set<String> seen) {
                for (int i = 0; i < fixtures.length(); i++) {
                    JSONObject o = fixtures.optJSONObject(i);
                    if (o == null) continue;
                    Match m = parseMatch(o);
                    if (m == null) continue;
                    finish(m, feed.sportId);
                    String key = m.fixtureId > 0 ? "f" + m.fixtureId : m.key();
                    if (!seen.add(key)) continue;
                    feed.matches.add(m);
                }
    }

    private static Match parseMatch(JSONObject o) {
                    Match m = new Match();
                    m.fixtureId = o.optLong("fixture_id");
                    m.title = o.optString("title");
                    m.league = o.optString("league");
                    m.home = o.optString("home_team");
                    m.away = o.optString("visiting_team");
                    m.status = o.optString("status");
                    if (o.has("home_team_score") && !o.isNull("home_team_score")) {
                        m.homeScore = o.optInt("home_team_score", -1);
                    }
                    if (o.has("visiting_team_score") && !o.isNull("visiting_team_score")) {
                        m.awayScore = o.optInt("visiting_team_score", -1);
                    }
                    m.women = isWomen(m.title, m.league, m.home, m.away);
                    m.start = parseUtc(o.optString("date"));
                    if (m.start <= 0) {
                        JSONObject local = o.optJSONObject("localtime");
                        if (local != null) {
                            String ymd = local.optString("ymd");
                            String time = local.optString("time");
                            m.start = parseLocal(ymd, time);
                            m.timeLabel = time;
                        }
                    }
                    if (m.start <= 0) return null;

                    JSONObject local = o.optJSONObject("localtime");
                    if ("inprogress".equals(m.status) || local != null && local.optInt("timeToStart", -1) == 0
                            && !"finished".equals(m.status)) {
                        m.status = "live";
                    }

                    if (o.has("topevent_prio") && !o.isNull("topevent_prio")) {
                        m.topPrio = o.optInt("topevent_prio", 99);
                        m.topTitle = o.optString("topevent_title");
                        m.topExcerpt = o.optString("topevent_excerpt");
                    }

                    JSONArray chans = o.optJSONArray("channels");
                    if (chans != null) {
                        for (int c = 0; c < chans.length(); c++) {
                            JSONObject ch = chans.optJSONObject(c);
                            if (ch == null) continue;
                            String name = ch.optString("name");
                            if (!name.isEmpty()) m.broadcasters.add(name);
                        }
                    }
                    StringBuilder sb = new StringBuilder();
                    for (String b : m.broadcasters) {
                        if (sb.length() > 0) sb.append(", ");
                        sb.append(b);
                    }
                    m.broadcasterLabel = sb.toString();
                    return m;
    }

    /** Sport, end time and time label; the label names the day when it is not today. */
    static void finish(Match m, int sportId) {
        m.sportId = sportId;
        m.end = "finished".equals(m.status) ? Math.min(System.currentTimeMillis() - 31 * 60000L,
                m.start + duration(sportId)) : m.start + duration(sportId);
        // The feed knows best: a match that drags on is not over.
        if ("live".equals(m.status)) m.end = Math.max(m.end,
                Math.min(System.currentTimeMillis() + 30 * 60000L, m.start + 12 * 3600000L));
        String hm = Util.hm(m.start);
        SimpleDateFormat day = new SimpleDateFormat("yyyyMMdd", Locale.US);
        // A game tonight at 01:00 still belongs to tonight.
        m.timeLabel = m.start - System.currentTimeMillis() < 12 * 3600000L
                || day.format(new Date(m.start)).equals(day.format(new Date()))
                ? hm : new SimpleDateFormat("EEE d/M", Lang.locale()).format(new Date(m.start)) + " " + hm;
    }

    private static long duration(int sportId) {
        long half = 30 * 60000L;
        switch (sportId) {
            case 1: case 7: case 12: case 13: case 14: case 8: return 4 * half + half / 2;
            case 2: case 5: return 5 * half;
            case 4: case 29: case 32: case 35: case 36: return 7 * half;
            case 16: case 18: case 28: case 31: return 9 * half;
            case 17: return 12 * half;
            default: return 6 * half;
        }
    }

    public static boolean isWomen(String title, String league, String home, String away) {
        String n = Util.norm(title + " " + league + " " + home + " " + away);
        if (n.contains("women s") || n.contains("liga f") || n.contains("uwcl")) return true;
        for (String w : n.split(" ")) {
            if (w.equals("dam") || w.equals("damer") || w.equals("damallsvenskan")
                    || w.equals("elitettan") || w.equals("sdhl") || w.equals("kvinnor") || w.equals("women") || w.equals("womens")
                    || w.equals("wta") || w.equals("lpga") || w.equals("wnba")
                    || w.equals("wsl") || w.equals("nwsl")
                    || w.equals("frauen") || w.equals("femminile") || w.equals("femenina")
                    || w.equals("feminine") || w.equals("feminina") || w.equals("dames")
                    || w.equals("kvinder") || w.equals("kvindeligaen")
                    || w.equals("naisten") || w.equals("naiset") || w.equals("kvinner")
                    || w.equals("toppserien") || w.equals("kobiet")) return true;
        }
        return false;
    }

    private static long parseUtc(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX"};
        for (String pattern : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
                f.setTimeZone(UTC);
                Date d = f.parse(raw);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    private static long parseLocal(String ymd, String time) {
        if (ymd == null || time == null || ymd.length() != 8) return 0;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd HH:mm", Locale.US);
            return f.parse(ymd + " " + time).getTime();
        } catch (Exception e) {
            return 0;
        }
    }
}
