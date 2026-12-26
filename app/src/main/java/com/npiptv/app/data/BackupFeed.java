package com.npiptv.app.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Backup fixtures from ESPN's public scoreboard (no key needed).
 * tvmatchen.nu is always the primary source: a backup match is only added when no
 * tvmatchen fixture with the same team pair (either order) starts within 45 minutes,
 * so backup only fills gaps or covers a sport whose tvmatchen feed is empty/failed.
 *
 * Verified endpoint:
 *   https://site.api.espn.com/apis/site/v2/sports/{sport}/{league}/scoreboard?dates=YYYYMMDD
 * ESPN's date is the US Eastern day, so one guide day maps onto one or two dates.
 */
public final class BackupFeed {
    private static BackupFeed instance;

    public interface Callback { void done(FootballFeed.Feed merged); }

    /** Source tag shown on backup cards. */
    public static final String SOURCE = "ESPN";

    private static final long TTL = 10 * 60 * 1000L;
    private static final long DEDUP_WINDOW = 45 * 60 * 1000L;
    private static final int REQUEST_TIMEOUT = 8000;

    /** ESPN {sport}/{league} path + display label per tvmatchen sportId. */
    private static final String[][] FOOTBALL = {
            {"soccer/eng.1", "Premier League"}, {"soccer/esp.1", "La Liga"},
            {"soccer/ita.1", "Serie A"}, {"soccer/ger.1", "Bundesliga"},
            {"soccer/fra.1", "Ligue 1"}, {"soccer/uefa.champions", "UEFA Champions League"},
            {"soccer/uefa.europa", "UEFA Europa League"}, {"soccer/usa.nwsl", "NWSL"}};
    private static final String[][] HOCKEY = {{"hockey/nhl", "NHL"}};
    private static final String[][] BASKET = {
            {"basketball/nba", "NBA"}, {"basketball/wnba", "WNBA"}};
    private static final String[][] NFL = {{"football/nfl", "NFL"}};

    private final ExecutorService coordinator = Executors.newSingleThreadExecutor();
    private final ExecutorService fetchers = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, List<FootballFeed.Match>> memory = new HashMap<>();
    private final Map<String, Long> memoryAt = new HashMap<>();

    private BackupFeed() {}

    public static synchronized BackupFeed get(Context c) {
        if (instance == null) instance = new BackupFeed();
        return instance;
    }

    private static String[][] leaguesFor(int feedId) {
        if (feedId == 1) return FOOTBALL;
        if (feedId == 2) return HOCKEY;
        if (feedId == 5) return BASKET;
        if (feedId == 4) return NFL;
        return null;
    }

    /** True if there is a verified backup source for this tvmatchen sportId. */
    public static boolean supports(int feedId) { return leaguesFor(feedId) != null; }

    /** Every tvmatchen sportId with a backup source (used for "Alla sporter"). */
    public static int[] supportedIds() { return new int[]{1, 2, 5, 4}; }

    /**
     * Adds backup matches that are missing from {@code base} (null when tvmatchen failed).
     * The callback runs on the main thread with a NEW feed, or with {@code base} itself
     * when nothing was added. The cached tvmatchen feed is never modified.
     */
    public void fill(final FootballFeed.Feed base, final int[] sportIds, final Callback cb) {
        coordinator.execute(new Runnable() {
            @Override public void run() {
                FootballFeed.Feed result = base;
                try {
                    result = merge(base, sportIds);
                } catch (Throwable ignored) {}
                final FootballFeed.Feed out = result;
                main.post(new Runnable() {
                    @Override public void run() { if (cb != null) cb.done(out); }
                });
            }
        });
    }

    private FootballFeed.Feed merge(FootballFeed.Feed base, int[] sportIds) {
        String date = base != null && base.date != null && !base.date.isEmpty()
                ? base.date : FootballFeed.dayKey();
        // From today even when tvmatchen had to look ahead: ESPN may have a match tonight.
        long from = dayStart(FootballFeed.dayKey());
        if (from <= 0) return base;
        long to = dayEnd(date);

        List<FootballFeed.Match> known = new ArrayList<>();
        if (base != null) known.addAll(base.matches);
        List<FootballFeed.Match> added = new ArrayList<>();
        for (int sid : sportIds) {
            List<FootballFeed.Match> list = sport(sid, date, from, to);
            if (list == null) continue;
            for (FootballFeed.Match b : list) {
                if (isDuplicate(b, known)) continue;
                known.add(b);
                added.add(b);
            }
        }
        if (added.isEmpty()) return base;

        FootballFeed.Feed out = new FootballFeed.Feed();
        out.date = date;
        out.asked = FootballFeed.dayKey();
        if (base != null) {
            out.sportId = base.sportId;
            out.fetchedAt = base.fetchedAt;
            out.matches.addAll(base.matches);
        } else {
            out.sportId = sportIds.length == 1 ? sportIds[0] : 0;
            // tvmatchen failed: let the guide retry it after about two minutes.
            out.fetchedAt = System.currentTimeMillis() - 3 * 60 * 1000L;
        }
        out.matches.addAll(added);
        for (FootballFeed.Match m : added) {
            if (m.end > System.currentTimeMillis() && m.start < dayEnd(FootballFeed.dayKey())) {
                out.date = FootballFeed.dayKey();
                break;
            }
        }
        return out;
    }

    /** Backup matches for one sport during the guide day, cached for 10 minutes. */
    private List<FootballFeed.Match> sport(final int feedId, String date, long from, long to) {
        String[][] leagues = leaguesFor(feedId);
        if (leagues == null) return null;
        String cacheKey = feedId + "|" + FootballFeed.dayKey() + "|" + date;
        synchronized (this) {
            Long at = memoryAt.get(cacheKey);
            List<FootballFeed.Match> cached = memory.get(cacheKey);
            if (at != null && cached != null && System.currentTimeMillis() - at < TTL) return cached;
        }
        List<Callable<List<FootballFeed.Match>>> tasks = new ArrayList<>();
        for (final String[] lg : leagues) {
            for (final String d : espnDates(from, to)) {
                tasks.add(new Callable<List<FootballFeed.Match>>() {
                    @Override public List<FootballFeed.Match> call() {
                        return fetchOne(lg[0], lg[1], d, feedId);
                    }
                });
            }
        }
        List<FootballFeed.Match> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int ok = 0;
        try {
            List<Future<List<FootballFeed.Match>>> done =
                    fetchers.invokeAll(tasks, 25, TimeUnit.SECONDS);
            for (Future<List<FootballFeed.Match>> f : done) {
                List<FootballFeed.Match> part = null;
                try {
                    if (!f.isCancelled()) part = f.get();
                } catch (Exception ignored) {}
                if (part == null) continue;
                ok++;
                for (FootballFeed.Match m : part) {
                    if (m.start < from || m.start >= to) continue;
                    if (!seen.add(m.key())) continue;
                    out.add(m);
                }
            }
        } catch (InterruptedException e) {
            return null;
        }
        // Cache only when at least one request worked, so outages are retried.
        if (ok == 0) return null;
        synchronized (this) {
            memory.put(cacheKey, out);
            memoryAt.put(cacheKey, System.currentTimeMillis());
        }
        return out;
    }

    /** One league/date scoreboard; null when the request or parsing fails. */
    private static List<FootballFeed.Match> fetchOne(String path, String label, String yyyymmdd, int feedId) {
        try {
            String raw = Http.get("https://site.api.espn.com/apis/site/v2/sports/" + path
                    + "/scoreboard?dates=" + yyyymmdd, REQUEST_TIMEOUT);
            if (raw == null || !raw.trim().startsWith("{")) return null;
            JSONArray events = new JSONObject(raw).optJSONArray("events");
            List<FootballFeed.Match> out = new ArrayList<>();
            if (events == null) return out;
            for (int i = 0; i < events.length(); i++) {
                FootballFeed.Match m = parseEvent(events.optJSONObject(i), label, feedId);
                if (m != null) out.add(m);
            }
            return out;
        } catch (IOException e) {
            // ESPN answers HTTP 400 for a league with no schedule on that date: that is
            // a valid "no matches" answer, not an outage.
            return "HTTP 400".equals(e.getMessage()) ? new ArrayList<FootballFeed.Match>() : null;
        } catch (Exception e) {
            return null;
        }
    }

    static FootballFeed.Match parseEvent(JSONObject e, String league, int feedId) {
        if (e == null) return null;
        JSONArray comps = e.optJSONArray("competitions");
        JSONObject comp = comps == null ? null : comps.optJSONObject(0);
        if (comp == null) return null;
        JSONArray teams = comp.optJSONArray("competitors");
        if (teams == null || teams.length() < 2) return null;

        JSONObject st = comp.optJSONObject("status");
        JSONObject stType = st == null ? null : st.optJSONObject("type");
        String state = stType == null ? "" : stType.optString("state");
        boolean completed = stType != null && stType.optBoolean("completed");

        String home = "", away = "";
        int homeScore = -1, awayScore = -1;
        for (int i = 0; i < teams.length(); i++) {
            JSONObject t = teams.optJSONObject(i);
            if (t == null) continue;
            JSONObject team = t.optJSONObject("team");
            String name = team == null ? "" : team.optString("displayName");
            int score = -1;
            if (!"pre".equals(state)) {
                try { score = Integer.parseInt(t.optString("score")); } catch (Exception ignored) {}
            }
            if ("home".equals(t.optString("homeAway"))) { home = name; homeScore = score; }
            else if ("away".equals(t.optString("homeAway"))) { away = name; awayScore = score; }
        }
        if (home.isEmpty() || away.isEmpty()) return null;
        long start = parseEspnTime(e.optString("date"));
        if (start <= 0) start = parseEspnTime(comp.optString("date"));
        if (start <= 0) return null;

        FootballFeed.Match m = new FootballFeed.Match();
        m.title = home + " - " + away;
        m.league = league;
        m.home = home;
        m.away = away;
        m.start = start;
        m.status = completed ? "finished" : "in".equals(state) ? "live" : "upcoming";
        FootballFeed.finish(m, feedId);
        m.homeScore = homeScore;
        m.awayScore = awayScore;
        m.women = FootballFeed.isWomen(m.title, league, home, away);
        m.source = SOURCE;
        // Information only: ESPN lists mostly US broadcasters, so they go in the label
        // and NOT in m.broadcasters (which drives local channel matching).
        List<String> names = new ArrayList<>();
        JSONArray bc = comp.optJSONArray("broadcasts");
        if (bc != null) {
            for (int b = 0; b < bc.length(); b++) {
                JSONObject one = bc.optJSONObject(b);
                JSONArray ns = one == null ? null : one.optJSONArray("names");
                if (ns == null) continue;
                for (int n = 0; n < ns.length(); n++) {
                    String s = ns.optString(n).trim();
                    if (!s.isEmpty() && !names.contains(s)) names.add(s);
                }
            }
        }
        if (!names.isEmpty()) {
            StringBuilder sb = new StringBuilder("US: ");
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(names.get(i));
            }
            m.broadcasterLabel = sb.toString();
        }
        return m;
    }

    // ---- dedup ---------------------------------------------------------------

    /** Same team pair (either order) and start within 45 minutes of a known match. */
    private static boolean isDuplicate(FootballFeed.Match b, List<FootballFeed.Match> known) {
        String bh = Util.norm(b.home), ba = Util.norm(b.away);
        for (FootballFeed.Match m : known) {
            if (Math.abs(m.start - b.start) > DEDUP_WINDOW) continue;
            String[] t = teamsOf(m);
            if (t == null) continue;
            if ((sameTeam(bh, t[0]) && sameTeam(ba, t[1]))
                    || (sameTeam(bh, t[1]) && sameTeam(ba, t[0]))) return true;
        }
        return false;
    }

    /** Normalized {home, away}; falls back to splitting the title ("A - B"). */
    static String[] teamsOf(FootballFeed.Match m) {
        String h = Util.norm(m.home), a = Util.norm(m.away);
        if (!h.isEmpty() && !a.isEmpty()) return new String[]{h, a};
        String title = m.title == null ? "" : m.title;
        String[] parts = title.split("\\s+(?:-|–|vs\\.?|v)\\s+");
        if (parts.length == 2) {
            h = Util.norm(parts[0]);
            a = Util.norm(parts[1]);
            if (!h.isEmpty() && !a.isEmpty()) return new String[]{h, a};
        }
        return null;
    }

    private static final Set<String> GENERIC = new HashSet<>(Arrays.asList(
            "city", "united", "real", "sporting", "athletic", "atletico", "inter", "club",
            "state", "north", "south", "west", "east", "new", "los", "san", "women"));

    /** Equal, whole-word containment, or the same distinctive first/last word. */
    static boolean sameTeam(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        String pa = " " + a + " ", pb = " " + b + " ";
        if ((a.length() >= 4 && pb.contains(pa)) || (b.length() >= 4 && pa.contains(pb))) return true;
        String[] wa = a.split(" "), wb = b.split(" ");
        String fa = wa[0], fb = wb[0], la = wa[wa.length - 1], lb = wb[wb.length - 1];
        if (fa.equals(fb) && fa.length() >= 5 && !GENERIC.contains(fa)) return true;
        if (la.equals(lb) && la.length() >= 4 && !GENERIC.contains(la)) return true;
        // "Man City" / "Manchester City": same last word and one first word abbreviates the other.
        return la.equals(lb) && wa.length >= 2 && wb.length >= 2
                && Math.min(fa.length(), fb.length()) >= 3
                && (fa.startsWith(fb) || fb.startsWith(fa));
    }

    // ---- time helpers ----------------------------------------------------------

    /** Start of the guide day: 05:00 local, like tvmatchen's dayBreakHour. */
    private static long dayStart(String date) {
        try {
            Calendar cal = Calendar.getInstance();
            cal.setTime(new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date));
            cal.set(Calendar.HOUR_OF_DAY, 5);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            return cal.getTimeInMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    private static long dayEnd(String date) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(dayStart(date));
        cal.add(Calendar.DAY_OF_YEAR, 1);
        return cal.getTimeInMillis();
    }

    /** ESPN scoreboard dates (US Eastern day) that overlap [from, to). */
    static Set<String> espnDates(long from, long to) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("America/New_York"));
        Set<String> out = new LinkedHashSet<>();
        for (long t = from; t < to; t += 12 * 3600000L) out.add(f.format(new Date(t)));
        out.add(f.format(new Date(to - 1)));
        return out;
    }

    static long parseEspnTime(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        String[] patterns = {"yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"};
        for (String p : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(p, Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date d = f.parse(raw);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }
}
