package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;

import com.npiptv.app.App;
import com.npiptv.app.data.FootballFeed;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.data.MatchResolver;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Sport;
import com.npiptv.app.data.SportsExtra;
import com.npiptv.app.data.Util;
import com.npiptv.app.data.WorldGuide;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Opens a fixture found in global search: resolves its channels on tap (never
 * during the search itself) and plays or links one.
 */
public final class MatchActions {

    private MatchActions() {}

    private static int openToken;
    private static volatile Map<String, List<MatchResolver.Hit>> known = new HashMap<>();
    private static volatile long knownAt;
    private static volatile int knownManual = -1;
    private static volatile String knownFor = "";

    /** A search still running must not pop up its dialog over another screen. */
    static void cancelOpen() { openToken++; }

    /** Result of the guide's own pass, reused by {@link #open}. */
    static void remember(Map<String, List<MatchResolver.Hit>> hits) {
        known = new HashMap<>(hits);
        knownAt = System.currentTimeMillis();
        knownManual = App.get().store.manualVersion();
        knownFor = savedKey();   // another source or other hidden groups: not these channels
    }

    /** The settings a saved result depends on: with other groups or hidden channels it is not used. */
    static String savedKey() {
        com.npiptv.app.data.Store st = App.get().store;
        return st.healthAccount() + "|" + st.sportGuideGroups() + "|" + st.showWomenMatches() + "|"
                + st.parentalEnabled() + "|" + st.tidyList() + "|" + st.hidden("live").keySet().hashCode() + "|"
                + st.hidden("cat").keySet().hashCode() + "|" + st.guideOrder() + "|" + st.homeCountry();
    }

    private static java.io.File savedFile(int sport) {
        return new java.io.File(App.get().getCacheDir(), "hits_" + sport + ".json");
    }

    /** Keeps the guide's result for the next start. Worker thread only. */
    static synchronized void save(int sport, String key, Map<String, List<MatchResolver.Hit>> hits) {
        try {
            org.json.JSONObject byMatch = new org.json.JSONObject();
            for (Map.Entry<String, List<MatchResolver.Hit>> e : hits.entrySet()) {
                org.json.JSONArray list = new org.json.JSONArray();
                for (MatchResolver.Hit h : e.getValue()) {
                    Models.Channel ch = h.channel;
                    list.put(new org.json.JSONArray().put(ch.id).put(ch.name).put(ch.logo).put(ch.group)
                            .put(ch.epgId).put(ch.num).put(ch.archive).put(ch.url).put(h.score).put(h.why));
                }
                byMatch.put(e.getKey(), list);
            }
            byte[] raw = new org.json.JSONObject().put("key", key).put("hits", byMatch).toString().getBytes("UTF-8");
            java.io.File f = savedFile(sport), tmp = new java.io.File(f.getPath() + ".tmp");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) { out.write(raw); }
            if (!tmp.renameTo(f)) tmp.delete();
        } catch (Exception e) { App.logError("save match channels", e); }
    }

    /** The result from the last run, empty when there is none for these settings. Worker thread only. */
    static synchronized Map<String, List<MatchResolver.Hit>> saved(int sport, String key) {
        Map<String, List<MatchResolver.Hit>> out = new HashMap<>();
        java.io.File f = savedFile(sport);
        if (!f.exists()) return out;
        try {
            byte[] raw = new byte[(int) f.length()];
            try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
                in.readFully(raw);
            }
            org.json.JSONObject o = new org.json.JSONObject(new String(raw, "UTF-8"));
            if (!key.equals(o.optString("key"))) return out;
            org.json.JSONObject byMatch = o.getJSONObject("hits");
            for (java.util.Iterator<String> it = byMatch.keys(); it.hasNext(); ) {
                String match = it.next();
                org.json.JSONArray list = byMatch.getJSONArray(match);
                List<MatchResolver.Hit> hits = new ArrayList<>();
                for (int i = 0; i < list.length(); i++) {
                    org.json.JSONArray a = list.getJSONArray(i);
                    Models.Channel ch = new Models.Channel();
                    ch.id = a.optString(0);
                    ch.name = a.optString(1);
                    ch.logo = a.optString(2);
                    ch.group = a.optString(3);
                    ch.epgId = a.optString(4);
                    ch.num = a.optString(5);
                    ch.archive = a.optBoolean(6);
                    ch.url = a.optString(7);
                    hits.add(MatchResolver.restored(ch, a.optInt(8), a.optString(9)));
                }
                out.put(match, hits);
            }
        } catch (Exception e) {
            App.logError("read match channels", e);
            out.clear();
        }
        return out;
    }

    public static void open(final Context c, final FootballFeed.Match m, final Runnable after) {
        if (m == null) return;
        final Source s = App.get().source;
        if (s == null) return;
        final int mine = ++openToken;
        // The guide has usually matched every channel already: open at once.
        List<MatchResolver.Hit> ready = System.currentTimeMillis() - knownAt < 10 * 60_000L
                && knownManual == App.get().store.manualVersion() && knownFor.equals(savedKey()) ? known.get(m.key()) : null;
        if (ready != null && !ready.isEmpty() && ready.get(0).score >= MatchResolver.LIKELY) {
            choose(c, m, ready, after);
            return;
        }
        android.widget.Toast.makeText(c, Lang.t("Finding channels…"), android.widget.Toast.LENGTH_SHORT).show();
        App.get().bg(new App.Job<List<MatchResolver.Hit>>() {
            @Override public List<MatchResolver.Hit> run() throws Exception {
                return resolve(s, java.util.Collections.singletonList(m), null, null, null).get(m.key());
            }
        }, new App.Done<List<MatchResolver.Hit>>() {
            @Override public void done(List<MatchResolver.Hit> value, Exception e) {
                if (mine != openToken) return;   // the user went somewhere else meanwhile
                if (e != null) App.logError("match channels", e);
                choose(c, m, value == null ? new ArrayList<MatchResolver.Hit>() : value, after);
            }
        });
    }

    /** The extra TV schedules, fetched side by side; a slow one is left out of this pass. */
    private static final java.util.concurrent.ExecutorService EXTRAS =
            java.util.concurrent.Executors.newFixedThreadPool(4);

    /**
     * Channels per match key, best first. Hidden and adult groups are left out; a manual
     * link is put first alongside the automatic hits. Worker thread only.
     *
     * @param usual groups that had the channels last time
     * @param early gets what the likeliest groups give, before the slow schedules and the rest of the list
     */
    static Map<String, List<MatchResolver.Hit>> resolve(Source s, List<FootballFeed.Match> matches,
                                                        final MatchResolver.Groups groups, java.util.Set<String> usual,
                                                        Early early) throws Exception {
        final MatchResolver r = new MatchResolver(matches, App.get().epg);
        List<String> order = App.get().store.guideOrder();
        String home = App.get().store.homeCountry();
        r.setOrder(order);
        r.setHome(home);
        WorldGuide.setHome(home);
        // The Swedish channels are in the match list already; another home country has only its own schedule.
        if (!"se".equals(home)) WorldGuide.ensure(App.get(), java.util.Collections.singleton(home));
        r.setSeen(App.get().store.seenHeights());
        java.util.Set<String> disciplines = new java.util.LinkedHashSet<>(), american = new java.util.LinkedHashSet<>();
        java.text.SimpleDateFormat day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US);
        day.setTimeZone(java.util.TimeZone.getTimeZone("America/New_York"));
        for (FootballFeed.Match m : matches) {
            String d = Sport.tvDiscipline(Sport.fromFeedId(m.sportId));
            if (!d.isEmpty()) disciplines.add(d);
            if (m.sportId == 1 || m.sportId == 2 || m.sportId == 4 || m.sportId == 5) {
                american.add(m.sportId + "|" + day.format(new java.util.Date(m.start)));
            }
        }
        List<java.util.concurrent.Future<List<SportsExtra.SweProgram>>> swe = new ArrayList<>();
        for (final String d : disciplines) {
            swe.add(EXTRAS.submit(new java.util.concurrent.Callable<List<SportsExtra.SweProgram>>() {
                @Override public List<SportsExtra.SweProgram> call() { return SportsExtra.swedish(App.get(), d); }
            }));
        }
        List<java.util.concurrent.Future<Map<String, List<String>>>> us = new ArrayList<>();
        for (final String d : american) {
            us.add(EXTRAS.submit(new java.util.concurrent.Callable<Map<String, List<String>>>() {
                @Override public Map<String, List<String>> call() {
                    return SportsExtra.usBroadcasters(d.charAt(0) - '0', d.substring(2));
                }
            }));
        }
        long deadline = System.currentTimeMillis() + (matches.size() == 1 ? 2500 : 6000);

        final Map<String, String> names = new HashMap<>();
        try {
            for (Models.Category cat : s.liveCategories()) names.put(cat.id, cat.name);
        } catch (Exception ignored) {}   // group names only refine the ranking
        final java.util.Set<String> hidden = App.get().store.hidden("live").keySet();
        final java.util.Set<String> hiddenCats = App.get().store.hidden("cat").keySet();
        final boolean parental = App.get().store.parentalEnabled();
        final Source.EachChannel visitor = new Source.EachChannel() {
            @Override public void visit(Models.Channel ch) {
                if (early != null && early.stopped()) throw new java.util.concurrent.CancellationException();
                String cat = names.get(ch.group);
                if (hidden.contains(ch.id) || hiddenCats.contains(ch.group)) return;
                if (cat != null && (hiddenCats.contains(cat) || parental && Util.isAdult(cat))) return;
                r.visit(ch, cat, groups);
            }
        };
        if (early != null) {
            java.util.Set<String> sports = new java.util.HashSet<>();
            for (FootballFeed.Match m : matches) sports.add(Sport.fromFeedId(m.sportId));
            String sport = sports.size() == 1 ? sports.iterator().next() : null;
            boolean picked = !App.get().store.sportGuideGroups().isEmpty();
            List<String> first = new ArrayList<>();
            for (Map.Entry<String, String> e : names.entrySet()) {
                boolean in = picked ? groups.allowed(e.getKey(), sport)
                        : usual.contains(e.getKey()) || MatchResolver.likelyGroup(e.getValue(), order, sport);
                if (in) first.add(e.getKey());
            }
            // SQLite takes 999 values in one question; with that many groups nothing is gained anyway.
            if (!first.isEmpty() && first.size() < 900 && first.size() < names.size()) {
                r.useGuide(false);
                s.eachLive(first, visitor);
                early.found(finish(s, r, matches, groups, names));
                r.useGuide(true);
            }
        }
        for (java.util.concurrent.Future<List<SportsExtra.SweProgram>> f : swe) {
            List<SportsExtra.SweProgram> list = await(f, deadline);
            if (list != null) r.addSwedish(list);
        }
        for (java.util.concurrent.Future<Map<String, List<String>>> f : us) r.addAmerican(await(f, deadline));
        r.addForeign(WorldGuide.programs(App.get()));
        s.eachLive(visitor);
        WorldGuide.ensure(App.get(), r.countries());
        return finish(s, r, matches, groups, names);
    }

    interface Early {
        void found(Map<String, List<MatchResolver.Hit>> hits);
        /** Another search has taken over: give up. */
        boolean stopped();
    }

    /** The hits so far, with manual links first and the names as they are shown. */
    private static Map<String, List<MatchResolver.Hit>> finish(Source s, MatchResolver r, List<FootballFeed.Match> matches,
                                                               MatchResolver.Groups groups, Map<String, String> names) {
        boolean parental = App.get().store.parentalEnabled();
        Map<String, List<MatchResolver.Hit>> out = r.finish(groups);
        for (FootballFeed.Match m : matches) {
            Models.Channel link = manualChannel(s, m);
            if (link == null || parental && Util.isAdult(names.get(link.group))) continue;
            List<MatchResolver.Hit> list = out.get(m.key());
            if (list == null) { list = new ArrayList<>(); out.put(m.key(), list); }
            for (int i = list.size() - 1; i >= 0; i--) {
                if (link.id != null && link.id.equals(list.get(i).channel.id)) list.remove(i);
            }
            list.add(0, MatchResolver.manual(link));
        }
        // Matched by the original name, shown by the tidy one.
        if (App.get().store.tidyList()) {
            for (List<MatchResolver.Hit> list : out.values()) {
                for (MatchResolver.Hit h : list) h.channel.name = com.npiptv.app.data.Tidy.clean(h.channel.name);
            }
        }
        return out;
    }

    private static <T> T await(java.util.concurrent.Future<T> f, long deadline) {
        try {
            return f.get(Math.max(1, deadline - System.currentTimeMillis()),
                    java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            return null;
        }
    }

    private static Models.Channel manualChannel(Source s, FootballFeed.Match m) {
        String id = App.get().store.manualChannelIdFor(m);
        if (id == null || id.isEmpty()) return null;
        try {
            Models.Channel ch = s.channelById(id);
            if (ch != null) return ch;
        } catch (Exception ignored) {}
        return manualFallback(s, id, App.get().store.manualChannelNameFor(m),
                App.get().store.manualChannelUrlFor(m));
    }

    /** Lists the candidates with the reason for each, plus adding or removing a manual link. */
    static void choose(final Context c, final FootballFeed.Match m, List<MatchResolver.Hit> hits,
                       final Runnable after) {
        choose(c, m, hits, after, new HashMap<String, String>());
    }

    /** Asks the channels one at a time (one connection) and shows the list again with the answers. */
    private static void compareDelay(final Context c, final FootballFeed.Match m, final List<MatchResolver.Hit> hits,
                                     final Runnable after) {
        final Source s = App.get().source;
        if (s == null) return;
        if (HealthTest.get(c).isRunning()) {
            Dialogs.info(c, Lang.t("Which channel is closest to live?"), Lang.t("A channel test is running. Cancel it first in Channel test."));
            return;
        }
        if (MiniPlayer.isVisible()) MiniPlayer.stop();
        final int mine = ++openToken;
        android.widget.Toast.makeText(c, Lang.t("Comparing the channels…"), android.widget.Toast.LENGTH_SHORT).show();
        App.get().bg(new App.Job<Map<String, String>>() {
            @Override public Map<String, String> run() {
                Map<String, String> out = new HashMap<>();
                for (MatchResolver.Hit h : hits.subList(0, Math.min(8, hits.size()))) {
                    if (mine != openToken || App.playerOpen || MiniPlayer.isVisible()) break;
                    try { out.put(h.channel.id, com.npiptv.app.data.TimeShift.behind(s.liveUrl(h.channel))); }
                    catch (Exception e) { out.put(h.channel.id, Lang.t("does not answer")); }
                }
                return out;
            }
        }, new App.Done<Map<String, String>>() {
            @Override public void done(Map<String, String> delays, Exception e) {
                if (mine == openToken && delays != null && !App.playerOpen) choose(c, m, hits, after, delays);
            }
        });
    }

    private static void choose(final Context c, final FootballFeed.Match m, final List<MatchResolver.Hit> hits,
                               final Runnable after, Map<String, String> delays) {
        if (hits.isEmpty()) {
            String body = (m.league == null || m.league.isEmpty() ? "" : m.league + "\n")
                    + (m.broadcasterLabel == null || m.broadcasterLabel.isEmpty()
                    ? "" : "TV: " + m.broadcasterLabel + "\n")
                    + (m.source != null && !m.source.isEmpty() ? Lang.t("Info from: ") + m.source + "\n" : "")
                    + Lang.t("\nNone of your channels seems to show the match. Choose a channel in the list.");
            Dialogs.details(c, m.title, m.timeLabel, body, Lang.t("Choose channel"), new Runnable() {
                @Override public void run() { pickOther(c, m, after); }
            }, null, null);
            return;
        }
        final Object remove = new Object();
        HealthTest health = HealthTest.get(c);
        List<ListPicker.Item> items = new ArrayList<>(), broken = new ArrayList<>();
        for (MatchResolver.Hit h : hits) {
            String state = health.state(h.channel.id);
            String sub = (h.score < MatchResolver.LIKELY ? Lang.t("Possible channel: ") : "") + h.why;
            if ("ok".equals(state)) sub += Lang.t("  ·  worked in the channel test");
            if ("bad".equals(state)) sub += Lang.t("  ·  broken in the channel test");
            String delay = delays.get(h.channel.id);
            int measured = App.get().store.matchDelay(h.channel.id);
            if (measured > 0) sub = Lang.t("about ") + com.npiptv.app.data.MatchClock.words(measured) + Lang.t(" behind the match  ·  ") + sub;
            else if (delay != null && !delay.isEmpty()) sub = delay + "  ·  " + sub;
            ("bad".equals(state) ? broken : items).add(new ListPicker.Item(h.channel.name, sub, h.channel));
        }
        items.addAll(broken);
        String linked = App.get().store.manualChannelIdFor(m);
        if (linked != null && !linked.isEmpty()) {
            items.add(new ListPicker.Item(Lang.t("Remove the chosen channel"), "", remove));
        }
        final Object compare = new Object();
        if (delays.isEmpty()) items.add(new ListPicker.Item(Lang.t("Which channel is closest to live?"), Lang.t("Shows how many seconds behind each channel is"), compare));
        items.add(new ListPicker.Item(Lang.t("Choose a channel yourself…"), "", null));
        ListPicker.show(c, m.title + "  ·  " + m.timeLabel, items, new ListPicker.Pick() {
            @Override public void pick(Object ref) {
                if (ref instanceof Models.Channel) play(c, (Models.Channel) ref, m);
                else if (ref == compare) compareDelay(c, m, hits, after);
                else if (ref == remove) {
                    App.get().store.setManualChannelFor(m, "", "");
                    if (after != null) after.run();
                } else pickOther(c, m, after);
            }
        });
    }

    private static void pickOther(Context c, FootballFeed.Match m, Runnable after) {
        ChannelPicker.pick(c, m, after);
    }

    /**
     * Channel for a manual link whose id lookup failed. Looks the saved name up
     * in the source first (M3U needs the real entry for its URL); a bare
     * id+name placeholder is only used when that finds nothing.
     */
    static Models.Channel manualFallback(Source s, String id, String name, String url) {
        // A saved URL makes the placeholder playable as is (M3U plays ch.url,
        // Xtream builds the URL from the id), so no catalogue search is needed.
        if (url != null && !url.isEmpty()) return manualPlaceholder(id, name, url);
        if (s != null && "m3u".equals(s.kind()) && name != null && !name.isEmpty()) {
            try {
                List<Models.Channel> hits = s.searchLive(name, 5);
                Models.Channel sameName = null;
                String want = Util.norm(name);
                for (Models.Channel ch : hits) {
                    if (ch == null) continue;
                    if (id != null && id.equals(ch.id)) return ch;
                    if (sameName == null && want.equals(Util.norm(ch.name))) sameName = ch;
                }
                if (sameName != null) return sameName;
            } catch (Exception ignored) {}
        }
        return manualPlaceholder(id, name, url);
    }

    /** Cheap stand-in for a manual link (no I/O), safe on the UI thread. */
    static Models.Channel manualPlaceholder(String id, String name, String url) {
        Models.Channel link = new Models.Channel();
        link.id = id;
        link.name = name == null || name.isEmpty() ? Lang.t("Own channel") : name;
        if (url != null && !url.isEmpty()) link.url = url;
        return link;
    }

    /** The raw stream skips the wait for whole segments; HLS stays as the second choice. */
    static void preferRaw(Players.Item it) {
        if (!App.get().store.lowDelay() || it.altUrl == null || !it.altUrl.endsWith(".ts")) return;
        String hls = it.url;
        it.url = it.altUrl;
        it.altUrl = hls;
    }

    /** Same buffers as the guide so rebuffering settings stay identical. */
    /** Football only: the source has the second each half started. */
    static void addClock(Players.Item it, FootballFeed.Match m) {
        if (m == null || m.sportId != 1) return;
        it.matchTitle = m.home.isEmpty() || m.away.isEmpty() ? m.title : m.home + " - " + m.away;
        it.matchStart = m.start;
    }

    private static void play(Context c, Models.Channel ch, FootballFeed.Match m) {
        Source s = App.get().source;
        if (s == null) return;
        Players.Item it = new Players.Item();
        it.url = s.liveUrl(ch);
        it.altUrl = s.liveUrlAlt(ch);
        preferRaw(it);
        it.title = ch.name;
        Models.Program now = null;
        try { now = App.get().epg.now(ch); } catch (Exception ignored) {}
        it.subtitle = now == null ? Lang.t("Live broadcast") : now.title;
        it.logo = ch.logo;
        it.live = true;
        it.epgId = ch.epgId;
        it.categoryId = ch.group;
        it.key = "live:" + ch.id;
        it.type = "live";
        it.id = ch.id;
        it.origin = "guide";
        addClock(it, m);
        try {
            App.get().store.addRecent(ch);
            App.get().store.setLastChannel(ch.id);
        } catch (Exception ignored) {}
        Players.open(c, it);
    }
}
