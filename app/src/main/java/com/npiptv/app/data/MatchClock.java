package com.npiptv.app.data;

import com.npiptv.app.Lang;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The clock of a football match as it is at the ground, from the second the halves started (ESPN).
 * What the picture shows minus this is the whole delay, also the part before the provider.
 */
public final class MatchClock {
    private static final String API = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/";
    private static final long HALF = 45 * 60_000L;

    private final String event;
    long first, pause, second, end;

    MatchClock(String event) { this.event = event; }

    /** Null when the match is not found. Blocking. */
    public static MatchClock find(FootballFeed.Match m) throws Exception {
        String day = BackupFeed.espnDates(m.start, m.start + 1).iterator().next();
        String id = eventId(new JSONObject(Http.get(API + "scoreboard?limit=400&dates=" + day, 12_000)), m);
        return id.isEmpty() ? null : new MatchClock(id).refresh();
    }

    /** A new object with what is known now. Blocking. */
    public MatchClock refresh() throws Exception {
        return parse(event, new JSONObject(Http.get(API + "summary?event=" + event, 12_000)));
    }

    private static String eventId(JSONObject board, FootballFeed.Match m) {
        JSONArray events = board.optJSONArray("events");
        List<FootballFeed.Match> found = new ArrayList<>();
        for (int i = 0; events != null && i < events.length(); i++) found.add(BackupFeed.parseEvent(events.optJSONObject(i), "", 1));
        int at = pick(found, m);
        return at < 0 ? "" : events.optJSONObject(at).optString("id");
    }

    /** Both teams, or one team when no other match at that time has it ("Sverige" is "Sweden" there). */
    static int pick(List<FootballFeed.Match> all, FootballFeed.Match m) {
        String[] mine = BackupFeed.teamsOf(m);
        int half = -1, halves = 0;
        for (int i = 0; mine != null && i < all.size(); i++) {
            FootballFeed.Match other = all.get(i);
            if (other == null || Math.abs(other.start - m.start) > 20 * 60_000L) continue;
            String[] t = BackupFeed.teamsOf(other);
            if (t == null) continue;
            boolean home = BackupFeed.sameTeam(mine[0], t[0]), away = BackupFeed.sameTeam(mine[1], t[1]);
            if (home && away) return i;
            if (home || away) { half = i; halves++; }
        }
        return halves == 1 ? half : -1;
    }

    private static MatchClock parse(String event, JSONObject summary) {
        MatchClock c = new MatchClock(event);
        JSONArray events = summary.optJSONArray("keyEvents");
        for (int i = 0; events != null && i < events.length(); i++) {
            JSONObject e = events.optJSONObject(i), type = e == null ? null : e.optJSONObject("type");
            if (type == null) continue;
            long at = BackupFeed.parseEspnTime(e.optString("wallclock"));
            String what = type.optString("type");
            if ("kickoff".equals(what)) c.first = at;
            else if ("halftime".equals(what)) c.pause = at;
            else if ("start-2nd-half".equals(what)) c.second = at;
            else if ("end-regular-time".equals(what)) c.end = at;
        }
        return c;
    }

    public boolean over() { return end > 0; }

    /** Match time in ms, -1 when it cannot be told. Runs on into the pause: the picture is not there yet. */
    public long at(long now) {
        if (first <= 0 || now < first || end > 0 && now > end + 10 * 60_000L) return -1;
        return second > 0 && now >= second ? HALF + now - second : now - first;
    }

    /** "56:12", "paus", "slut" or "". */
    public String text(long now) {
        long t = at(now);
        if (t < 0) return "";
        if (end > 0 && now >= end) return Lang.t("finished");
        if (pause > 0 && now >= pause && (second <= 0 || now < second)) return Lang.t("half-time");
        return String.format(java.util.Locale.ROOT, "%d:%02d", t / 60_000, t / 1000 % 60);
    }

    /** 72 -> "1 min 12 s". */
    public static String words(int seconds) {
        return (seconds >= 60 ? seconds / 60 + " min " : "") + seconds % 60 + " s";
    }
}
