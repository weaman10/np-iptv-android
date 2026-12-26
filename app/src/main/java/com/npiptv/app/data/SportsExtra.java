package com.npiptv.app.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Extra TV-schedule sources used to verify where a match is shown:
 * tvprogramidag.se (Swedish linear channels) and ESPN (NBA/NFL/NHL broadcasters).
 */
public final class SportsExtra {
    private SportsExtra() {}

    public static final class SweProgram {
        public String title = "";
        public String channel = "";
        public long start;
        public long end;
        public String country = "";
        public String desc = "";
    }

    private static final Map<String, List<SweProgram>> sweMemory = new HashMap<>();
    private static final Map<String, Long> sweAt = new HashMap<>();
    private static final long SWE_TTL = 10 * 60 * 1000L;

    private static final Map<String, Map<String, List<String>>> usMemory = new HashMap<>();
    private static final Map<String, Long> usAt = new HashMap<>();
    private static final long US_TTL = 30 * 60 * 1000L;

    /** Swedish linear TV programmes for one discipline (fotboll, ishockey, ...). */
    private static final Map<String, Long> sweFailed = new HashMap<>();

    public static List<SweProgram> swedish(Context c, String discipline) {
        List<SweProgram> out = new ArrayList<>();
        if (discipline == null || discipline.isEmpty()) return out;
        // The lock only guards the cache maps; the HTTP call below runs outside it, so
        // one slow request never blocks callers that already have a cached answer.
        synchronized (SportsExtra.class) {
            Long at = sweAt.get(discipline);
            List<SweProgram> cached = sweMemory.get(discipline);
            if (at != null && cached != null && System.currentTimeMillis() - at < SWE_TTL) {
                return new ArrayList<>(cached);
            }
            Long failed = sweFailed.get(discipline);
            if (failed != null && System.currentTimeMillis() - failed < 60_000L) return out;
        }
        try {
            String url = "https://tvprogramidag.se/api/public/v1/sport?discipline="
                    + java.net.URLEncoder.encode(discipline, "UTF-8");
            String raw = Http.get(url, 12000);
            JSONObject o = new JSONObject(raw);
            JSONArray arr = o.optJSONArray("programs");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject p = arr.optJSONObject(i);
                    if (p == null) continue;
                    SweProgram sp = new SweProgram();
                    sp.title = p.optString("title");
                    JSONObject ch = p.optJSONObject("channel");
                    sp.channel = ch == null ? "" : ch.optString("name");
                    sp.start = parseIso(p.optString("start"));
                    sp.end = parseIso(p.optString("end"));
                    if (sp.start > 0 && sp.end > sp.start && !sp.channel.isEmpty()) out.add(sp);
                }
            }
        } catch (Exception e) {
            // Asked again in a minute, so a dead site does not slow every match down.
            synchronized (SportsExtra.class) { sweFailed.put(discipline, System.currentTimeMillis()); }
            return out;
        }
        synchronized (SportsExtra.class) {
            sweMemory.put(discipline, out);
            sweAt.put(discipline, System.currentTimeMillis());
        }
        return new ArrayList<>(out);
    }

    private static long parseIso(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        String[] pats = {"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSSZ", "yyyy-MM-dd'T'HH:mm:ssZ"};
        raw = raw.replaceAll("([+-]\\d\\d):(\\d\\d)$", "$1$2");   // XXX needs Android 7
        for (String pat : pats) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(pat, Locale.US);
                f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                Date d = f.parse(raw);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    /**
     * ESPN broadcasters keyed by normalized "home|away" (both orders also tried).
     * feedId 5 = NBA, 4 = NFL, 2 = NHL.
     */
    public static Map<String, List<String>> usBroadcasters(int feedId, String yyyymmdd) {
        String path = feedId == 1 ? "soccer/all" : feedId == 5 ? "basketball/nba"
                : feedId == 4 ? "football/nfl" : feedId == 2 ? "hockey/nhl" : "";
        if (path.isEmpty()) return new HashMap<>();
        String key = path + "|" + yyyymmdd;
        synchronized (SportsExtra.class) {
            Map<String, List<String>> cached = usMemory.get(key);
            Long at = usAt.get(key);
            if (cached != null && at != null && System.currentTimeMillis() - at < US_TTL) {
                return cached;
            }
        }
        Map<String, List<String>> out = new HashMap<>();
        try {
            String url = "https://site.api.espn.com/apis/site/v2/sports/" + path
                    + "/scoreboard?dates=" + yyyymmdd + "&limit=300";
            String raw = Http.get(url, 12000);
            JSONObject root = new JSONObject(raw);
            JSONArray events = root.optJSONArray("events");
            if (events != null) {
                for (int i = 0; i < events.length(); i++) {
                    JSONObject e = events.optJSONObject(i);
                    if (e == null) continue;
                    JSONArray comps = e.optJSONArray("competitions");
                    JSONObject comp = comps == null || comps.length() == 0 ? null : comps.optJSONObject(0);
                    if (comp == null) continue;
                    List<String> names = new ArrayList<>();
                    JSONArray bc = comp.optJSONArray("broadcasts");
                    if (bc != null) {
                        for (int b = 0; b < bc.length(); b++) {
                            JSONObject one = bc.optJSONObject(b);
                            JSONArray ns = one == null ? null : one.optJSONArray("names");
                            if (ns == null) continue;
                            for (int n = 0; n < ns.length(); n++) addName(names, ns.optString(n));
                        }
                    }
                    JSONArray geo = comp.optJSONArray("geoBroadcasts");
                    if (geo != null) {
                        for (int g = 0; g < geo.length(); g++) {
                            JSONObject one = geo.optJSONObject(g);
                            JSONObject media = one == null ? null : one.optJSONObject("media");
                            if (media != null) addName(names, media.optString("shortName"));
                        }
                    }
                    JSONArray teams = comp.optJSONArray("competitors");
                    if (teams == null || teams.length() < 2) continue;
                    String a = teamName(teams.optJSONObject(0));
                    String b = teamName(teams.optJSONObject(1));
                    if (a.isEmpty() || b.isEmpty()) continue;
                    out.put(Util.norm(a) + "|" + Util.norm(b), names);
                    out.put(Util.norm(b) + "|" + Util.norm(a), names);
                    // "City"/"United" is too loose for football: it pairs the wrong clubs.
                    if (feedId != 1) {
                        out.put(lastWord(a) + "|" + lastWord(b), names);
                        out.put(lastWord(b) + "|" + lastWord(a), names);
                    }
                }
            }
        } catch (Exception e) {
            return out;
        }
        synchronized (SportsExtra.class) {
            usMemory.put(key, out);
            usAt.put(key, System.currentTimeMillis());
        }
        return out;
    }

    public static List<String> forMatch(Map<String, List<String>> map,
                                        String home, String away) {
        if (map == null || map.isEmpty()) return new ArrayList<>();
        List<String> names = map.get(Util.norm(home) + "|" + Util.norm(away));
        if (names == null) names = map.get(lastWord(home) + "|" + lastWord(away));
        return names == null ? new ArrayList<String>() : names;
    }

    private static void addName(List<String> names, String name) {
        if (name == null) return;
        String n = name.trim();
        if (n.isEmpty()) return;
        for (String old : names) if (old.equalsIgnoreCase(n)) return;
        names.add(n);
    }

    private static String teamName(JSONObject c) {
        if (c == null) return "";
        JSONObject team = c.optJSONObject("team");
        return team == null ? "" : team.optString("displayName");
    }

    private static String lastWord(String team) {
        String n = Util.norm(team);
        if (n.isEmpty()) return "";
        String[] parts = n.split(" ");
        return parts.length == 0 ? "" : parts[parts.length - 1];
    }
}
