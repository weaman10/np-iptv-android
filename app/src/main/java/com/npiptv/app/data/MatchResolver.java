package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the channels that show each fixture. Every channel is looked at once; the fixtures are
 * indexed by team word and broadcaster, so the cost does not grow with channels x fixtures.
 * One instance per run, one thread.
 */
public final class MatchResolver {

    /** From this score a channel is believed to show the match; below it is only a suggestion. */
    public static final int LIKELY = 50;
    public static final int MANUAL = 1000;
    private static final int NAME = 90, EPG = 85, SWEDISH = 82, LISTED = 80, US = 70,
            EPG_TEXT = 65, ONE_TEAM = 60, LEAGUE = 55, FOREIGN = 45, MAYBE = 20;
    private static final int WORLD = 78;
    private static final int MAX_HITS = 24;
    private static final long MIN = 60_000L;

    public static final class Hit {
        public final Models.Channel channel;
        public int score;
        public String why;
        private int rank;
        Hit(Models.Channel ch, int score, String why) { channel = ch; this.score = score; this.why = why; }
    }

    /** A hit read back from disk. */
    public static Hit restored(Models.Channel ch, int score, String why) { return new Hit(ch, score, why); }

    public static Hit manual(Models.Channel ch) { return new Hit(ch, MANUAL, Lang.t("Chosen by you")); }

    private static final class Item {
        final FootballFeed.Match m;
        final String sport;
        final Teams.Team home, away;
        final String league, paddedLeague;
        final Set<String> brands = new LinkedHashSet<>();
        final Map<String, Hit> hits = new LinkedHashMap<>(), outside = new LinkedHashMap<>();
        Item(FootballFeed.Match m) {
            this.m = m;
            sport = Sport.fromFeedId(m.sportId);
            String h = m.home == null ? "" : m.home, a = m.away == null ? "" : m.away;
            if (h.trim().isEmpty() || a.trim().isEmpty()) {
                String[] p = (m.title == null ? "" : m.title).split("\\s+(?:-|–|vs\\.?|v)\\s+");
                if (p.length == 2) { h = p[0]; a = p[1]; } else { h = ""; a = ""; }
            }
            Teams.Team th = Teams.of(h), ta = Teams.of(a);
            if (th.isEmpty() || ta.isEmpty()) { th = Teams.event(m.title); ta = null; }
            home = th;
            away = ta;
            league = Util.normUncached(m.league);
            paddedLeague = " " + league + " ";
        }
    }

    /** One programme that shows (or probably shows) a fixture. */
    private static final class Evidence {
        final Item item; final int score; final String why;
        Evidence(Item i, int score, String why) { item = i; this.score = score; this.why = why; }
    }

    /** Proof from a foreign schedule: the country it came from and what it shows. */
    private static final class Foreign {
        final String country; final Evidence e;
        Foreign(String country, Evidence e) { this.country = country; this.e = e; }
    }

    private final List<Item> items = new ArrayList<>();
    private final Map<String, List<Item>> byWord = new HashMap<>();
    private final Map<String, List<Evidence>> byBroadcaster = new HashMap<>();
    /** Foreign programmes by foreignKey of their channel name. */
    private final Map<String, List<Foreign>> foreign = new HashMap<>();
    private final Set<String> foreignStarts = new HashSet<>(ALIAS_STARTS);
    private final Set<String> seenCountries = new HashSet<>();
    /** Compact starts of the broadcaster names: a cheap test before the name is normalised. */
    private final Set<String> starts = new HashSet<>();
    private final Map<String, List<Models.Channel>> brandChannels = new HashMap<>();
    private final Map<String, List<Models.Channel>> dedicated = new HashMap<>();
    /** By identity of the programme list: the variants of a channel share one guide entry. */
    private final Map<List<Models.Program>, List<Evidence>> epgEvidence = new java.util.IdentityHashMap<>();
    private final Set<String> guideStarts = new HashSet<>();
    private boolean guideRead, useGuide = true;
    private final Epg epg;
    private long from = Long.MAX_VALUE, to;

    /** Countries in the order their channels are listed. */
    private List<String> order = Arrays.asList("se", "uk", "us");
    /** Country of the channels that are only suggestions. */
    private final Map<String, String> suggestedFrom = new HashMap<>();

    /** The chosen country first, then those in the viewer's group filter ("UK, SE"), the home country, Swedish, British, American. */
    public static List<String> order(String chosen, String filter, String home) {
        Set<String> out = new LinkedHashSet<>();
        if (!chosen.isEmpty()) out.add(chosen);
        for (String w : Util.normUncached(filter).split(" ")) {
            String c = COUNTRY.get(w);
            if (c != null) out.add(c);
        }
        Collections.addAll(out, home, "se", "uk", "us");
        return new ArrayList<>(out);
    }

    /** Reading the TV guide takes seconds on a TV: the first quick look at the likeliest groups goes without. */
    public void useGuide(boolean on) { useGuide = on; }

    public void setOrder(List<String> countries) { order = countries; }

    /** Channels without a country tag are believed to come from here. */
    private String home = "se";
    public void setHome(String country) { home = country; }

    private static final Pattern SPORTY = Pattern.compile("sport|\\b(?:ppv|events?|viaplay|dazn|espn|c more|sky|tnt)\\b");

    /**
     * Groups worth looking in first: all of the first country, and the sports groups of the others.
     * @param sport the only sport asked for, null = several
     */
    public static boolean likelyGroup(String name, List<String> order, String sport) {
        String n = Util.normUncached(name), type = Sport.typeFromText(name), c = country("", name);
        boolean typed = type != null && !"other".equals(type);
        if (typed && sport != null && !sport.equals(type)) return false;
        if (!order.isEmpty() && c.equals(order.get(0))) return true;
        return (typed || SPORTY.matcher(n).find()) && (c.isEmpty() || order.contains(c));
    }

    public MatchResolver(List<FootballFeed.Match> matches, Epg epg) {
        this.epg = epg != null && epg.isLoaded() ? epg : null;
        for (FootballFeed.Match m : matches) {
            Item it = new Item(m);
            items.add(it);
            from = Math.min(from, m.start - 60 * MIN);
            to = Math.max(to, m.end);
            index(it, it.home);
            if (it.away != null) index(it, it.away);
            for (String b : m.broadcasters) {
                if (ChannelNames.isStreaming(b)) it.brands.add(brand(b));
                else addBroadcaster(b, new Evidence(it, LISTED, Lang.t("Shown on ") + b));
            }
            if (it.sport != null && !"football".equals(it.sport) && !"hockey".equals(it.sport)
                    && !dedicated.containsKey(it.sport)) {
                dedicated.put(it.sport, new ArrayList<Models.Channel>());
            }
        }
        for (Item it : items) for (String b : it.brands) {
            if (!brandChannels.containsKey(b)) brandChannels.put(b, new ArrayList<Models.Channel>());
        }
    }

    private void index(Item it, Teams.Team t) {
        for (String w : t.indexWords()) {
            List<Item> list = byWord.get(w);
            if (list == null) byWord.put(w, list = new ArrayList<>());
            if (!list.contains(it)) list.add(it);
        }
    }

    /** "TV4 Play Sport Total" -> "tv4 play", "Viaplay SE" -> "viaplay". */
    private static String brand(String broadcaster) {
        // "Global NBA League Pass" -> nba, not the Canadian Global channels.
        String[] w = Util.normUncached(broadcaster).replaceFirst("^global (?=.)", "").split(" ");
        return w.length > 1 && (w[1].equals("play") || w[1].equals("video")) ? w[0] + " " + w[1] : w[0];
    }

    private void addBroadcaster(String name, Evidence e) {
        String key = ChannelNames.broadcastKey(name);
        if (key.isEmpty()) return;
        List<Evidence> list = byBroadcaster.get(key);
        if (list == null) byBroadcaster.put(key, list = new ArrayList<>());
        list.add(e);
        addStarts(key, starts);
    }

    private static void addStarts(String key, Set<String> starts) {
        String[] w = key.split(" ");
        String start = w.length == 1 ? w[0] : w[0] + w[1];
        starts.add(start.replaceAll("\\d+$", ""));
        // Names ChannelNames maps to the current brand.
        if (key.startsWith("v ")) { starts.add("viasat"); starts.add("vultra"); }
        if (key.startsWith("tv4")) { starts.add("cmore"); starts.add("sportkanalen"); }
    }

    /** Swedish linear TV schedule. */
    public void addSwedish(List<SportsExtra.SweProgram> programs) {
        for (SportsExtra.SweProgram p : programs) {
            for (Evidence e : evidence(p.title, "", p.start, p.end)) {
                addBroadcaster(p.channel, new Evidence(e.item,
                        e.score == EPG ? SWEDISH : e.score, Lang.t("Swedish TV guide: ") + p.title));
            }
        }
    }

    public void addAmerican(Map<String, List<String>> broadcasters) {
        if (broadcasters == null || broadcasters.isEmpty()) return;
        for (Item it : items) {
            for (String b : SportsExtra.forMatch(broadcasters, it.m.home, it.m.away)) {
                if (!ChannelNames.isStreaming(b)) addForeign("us", b, new Evidence(it, US, Lang.t("Shown in the US on ") + b));
            }
        }
    }

    /** A foreign schedule entry: kept by channel key with the country it belongs to. */
    private void addForeign(String country, String channel, Evidence e) {
        String key = foreignKey(channel);
        if (key.isEmpty()) return;
        List<Foreign> list = foreign.get(key);
        if (list == null) foreign.put(key, list = new ArrayList<>());
        list.add(new Foreign(country, e));
        // "CANAL+ SPORT" (canalsport) and "CANAL PLUS SPORT" (canalplussport) must both be let in.
        String[] w = key.split(" ");
        String start = w.length == 1 ? w[0] : w[0] + w[1];
        foreignStarts.add(start);
        foreignStarts.add(start.replaceAll("\\d+$", ""));
        foreignStarts.add(key.replace(" plus", "").replace(" ", ""));
    }

    /** Foreign programmes that show the fixtures, with the country of each. */
    public void addForeign(List<SportsExtra.SweProgram> programs) {
        if (programs == null || programs.isEmpty()) return;
        for (SportsExtra.SweProgram p : programs) {
            if (p.start <= 0 || p.end <= p.start || p.channel == null || p.channel.isEmpty()) continue;
            if (!onAirWithAny(p.start, p.end)) continue;   // before any text work: there are 25 000+ programmes
            if ("se".equals(p.country)) {
                for (Evidence e : evidence(p.title, p.desc, p.start, p.end)) {
                    addBroadcaster(p.channel.replaceAll("\\[[^\\]]*\\]", " "), new Evidence(e.item,
                            e.score == EPG ? SWEDISH : e.score, Lang.t("Swedish TV guide: ") + p.title));
                }
                continue;
            }
            String title = p.title == null ? "" : p.title;
            String desc = p.desc == null ? "" : p.desc;
            String normTitle = Util.normUncached(title);
            Teams.Text head = new Teams.Text(normTitle);
            boolean women = FootballFeed.isWomen(title, "", "", "");
            String type = Sport.named(title);
            Set<Item> done = new HashSet<>();
            for (Item it : candidates(head)) {
                if (!airs(p.start, p.end, it.m) || it.away == null || women && !it.m.women) continue;
                if (!fits(type, it) || !Teams.both(head, it.home, it.away)) continue;
                done.add(it);
                addForeign(p.country, p.channel,
                        new Evidence(it, WORLD, Lang.t("Guide ") + upper(p.country) + ": " + title));
            }
            if (desc.isEmpty()) continue;
            // Teams named only in the description: the text is normalised once per programme.
            Teams.Text all = new Teams.Text(normTitle + " " + Util.normUncached(desc));
            for (Item it : candidates(all)) {
                if (done.contains(it) || !nearKickoff(p.start, it.m) || it.away == null
                        || women && !it.m.women) continue;
                if (!fits(type, it) || !Teams.both(all, it.home, it.away)) continue;
                addForeign(p.country, p.channel,
                        new Evidence(it, EPG_TEXT, Lang.t("Guide ") + upper(p.country) + ": " + title));
            }
        }
    }

    private static String upper(String s) { return s == null ? "" : s.toUpperCase(Locale.ROOT); }

    /** Countries seen in the channel names, for the foreign guide fetch. */
    public Set<String> countries() { return new HashSet<>(seenCountries); }

    private static final Map<String, String> FOREIGN_ALIAS = new HashMap<>();
    static {
        FOREIGN_ALIAS.put("usa net", "usa network");
        FOREIGN_ALIAS.put("tele", "telemundo");
        FOREIGN_ALIAS.put("fs1", "fox sports1");
        FOREIGN_ALIAS.put("fs1 fox sports1", "fox sports1");
        FOREIGN_ALIAS.put("fs2", "fox sports2");
        FOREIGN_ALIAS.put("fs2 fox sports2", "fox sports2");
    }
    private static final Set<String> ALIAS_STARTS = new HashSet<>();
    static {
        for (String s : FOREIGN_ALIAS.keySet()) ALIAS_STARTS.add(s.replace(" ", ""));
        for (String s : FOREIGN_ALIAS.values()) ALIAS_STARTS.add(s.replace(" ", ""));
    }

    /**
     * Channel-name key for foreign matching: no parenthesised or bracketed text, "plus"
     * spelled out, country tags at either end dropped (but "USA" is a brand), then the
     * broadcaster key. "US: ESPN HD" -> "espn", "USA Net" -> "usa network".
     */
    public static String foreignKey(String name) {
        if (name == null) return "";
        String n = name.replaceAll("\\([^)]*\\)", " ").replaceAll("\\[[^\\]]*\\]", " ")
                .replace("+", " plus ");
        n = Util.normUncached(n);
        if (n.isEmpty()) return "";
        List<String> words = new ArrayList<>();
        for (String w : n.split(" ")) {
            if (w.isEmpty() || w.equals("digital") || w.equals("mono")) continue;
            words.add(w);
        }
        while (words.size() > 1 && COUNTRY.containsKey(words.get(0))
                && !("usa".equals(words.get(0)) && words.get(1).startsWith("net"))) words.remove(0);
        while (words.size() > 1 && COUNTRY.containsKey(words.get(words.size() - 1))) {
            words.remove(words.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (String w : words) sb.append(sb.length() == 0 ? "" : " ").append(w);
        if (sb.length() == 0) return "";
        String key = ChannelNames.broadcastKey(sb.toString());
        String alias = FOREIGN_ALIAS.get(key);
        return alias == null ? key : alias;
    }

    /** @param allowed the channel's group is one the guide may link this sport from */
    public interface Groups { boolean allowed(String group, String sport); }

    public void visit(Models.Channel ch, String category, Groups groups) {
        if (ch == null || ch.id == null || ch.name == null) return;
        String n = Util.normUncached(ch.name);
        if (n.isEmpty() || ch.name.startsWith("##") || ch.name.startsWith("==") || ch.name.startsWith("--")) return;
        String country = country(n, category);
        if (!country.isEmpty()) seenCountries.add(country);
        byName(ch, n, groups, country);
        String compact = n.replace(" ", "");
        byBroadcaster(ch, compact, groups, country);
        byForeign(ch, compact, groups, country);
        if (epg != null && useGuide) for (Evidence e : guide(ch, compact)) add(e.item, ch, e.score, e.why, groups, country);
        collectSuggestions(ch, n, country);
    }

    private void byName(Models.Channel ch, String n, Groups groups, String country) {
        Teams.Text text = null;
        Set<Item> seen = null;
        String type = null;
        boolean women = false, dayKnown = false;
        for (String w : Teams.canonical(n)) {
            List<Item> list = byWord.get(w);
            if (list == null) continue;
            if (text == null) {
                text = new Teams.Text(n);
                seen = new HashSet<>();
                type = Sport.typeFromText(ch.name);
                women = FootballFeed.isWomen(ch.name, "", "", "");
            }
            for (Item it : list) {
                if (!seen.add(it)) continue;
                if (type != null && !"other".equals(type) && it.sport != null && !type.equals(it.sport)) continue;
                if (women && !it.m.women) continue;
                boolean both = Teams.both(text, it.home, it.away);
                if (!both && Teams.hit(text, it.home) != Teams.NAMED
                        && (it.away == null || Teams.hit(text, it.away) != Teams.NAMED)) continue;
                if (!dayFits(ch.name, it.m.start)) continue;
                boolean time = timeFits(ch.name, it.m.start);
                if (it.away == null) {
                    // An event title ("Darts-VM") says nothing about which session: ask for the time.
                    if (both && time) add(it, ch, NAME, Lang.t("The match is in the channel name"), groups, country);
                } else if (both) {
                    add(it, ch, time ? NAME + 5 : NAME, Lang.t("The match is in the channel name"), groups, country);
                } else if (time) {
                    add(it, ch, ONE_TEAM, Lang.t("Teams and time are in the channel name"), groups, country);
                }
            }
        }
    }

    private void byBroadcaster(Models.Channel ch, String compact, Groups groups, String country) {
        if (!containsAny(compact, starts)) return;
        String key = ChannelNames.broadcastKey(ch.name);
        List<Evidence> list = byBroadcaster.get(key);
        if (list == null && key.endsWith("1") && key.length() > 6) {
            // "Eurosport" = "Eurosport 1", "V Sport Premium" = "V Sport Premium 1".
            list = byBroadcaster.get(key.substring(0, key.length() - 1));
        }
        if (list == null) return;
        for (Evidence e : list) {
            boolean foreign = !country.isEmpty() && !"se".equals(country);   // "TV4" exists in Poland too
            add(e.item, ch, foreign ? FOREIGN : e.score, e.why, groups, country.isEmpty() ? "se" : country);
        }
    }

    /** Foreign schedules: the same country scores fully, an unknown country only a hint. */
    private void byForeign(Models.Channel ch, String compact, Groups groups, String country) {
        if (foreign.isEmpty() || !containsAny(compact, foreignStarts)) return;
        String key = foreignKey(ch.name);
        List<Foreign> list = foreign.get(key);
        if (list == null && key.endsWith("1") && key.length() > 6) {
            list = foreign.get(key.substring(0, key.length() - 1));
        }
        if (list == null) list = foreign.get(key + "1");
        if (list == null) return;
        for (Foreign f : list) {
            int score;
            if ("us".equals(f.country)) {
                // The American list is the broadcaster, not the country of the channel.
                if (!country.isEmpty() && !country.equals("us") && !country.equals("ca")) continue;
                score = f.e.score;
            } else if (country.equals(f.country)) {
                score = f.e.score;
            } else if (country.isEmpty()) {
                score = home.equals(f.country) ? f.e.score : FOREIGN;
            } else continue;
            add(f.e.item, ch, score, f.e.why, groups, country.isEmpty() ? f.country : country);
        }
    }

    /** Reads the guide once and keeps only the entries that show a fixture. */
    private void readGuide() {
        guideRead = true;
        for (Map.Entry<List<Models.Program>, List<String>> e : epg.entries().entrySet()) {
            List<Evidence> found = new ArrayList<>();
            for (Models.Program p : Epg.between(e.getKey(), from, to)) {
                if (onAirWithAny(p.start, p.end)) found.addAll(evidence(p.title, p.desc, p.start, p.end));
            }
            if (found.isEmpty()) continue;
            epgEvidence.put(e.getKey(), found);
            for (String name : e.getValue()) addStarts(name, guideStarts);
        }
    }

    private boolean onAirWithAny(long start, long end) {
        for (Item it : items) if (airs(start, end, it.m) || nearKickoff(start, it.m)) return true;
        return false;
    }

    private List<Evidence> guide(Models.Channel ch, String compact) {
        if (!guideRead) readGuide();
        if (epgEvidence.isEmpty()) return Collections.emptyList();
        List<Models.Program> list = epg.byGuideId(ch);
        if (list == null) {
            // Looking a channel up by name is slow: only for names like those of the found entries.
            if (!containsAny(compact, guideStarts)) return Collections.emptyList();
            list = epg.programsFor(ch);
        }
        List<Evidence> hit = epgEvidence.get(list);
        return hit == null ? Collections.<Evidence>emptyList() : hit;
    }

    private static boolean containsAny(String compact, Set<String> starts) {
        for (String s : starts) if (compact.contains(s)) return true;
        return false;
    }

    /** Fixtures a programme shows, judged by its teams, league, sport and time. */
    private List<Evidence> evidence(String title, String desc, long start, long end) {
        List<Evidence> out = new ArrayList<>();
        if (start >= to || end <= from) return out;
        String norm = Util.normUncached(title);
        Teams.Text head = new Teams.Text(norm), all = null;
        List<Item> one = new ArrayList<>();
        // Most programmes name no team at all: the sport and the rest are worked out only for those that do.
        Set<Item> inTitle = candidates(head);
        boolean women = !inTitle.isEmpty() && FootballFeed.isWomen(title, "", "", "");
        String named = inTitle.isEmpty() ? null : Sport.named(title);   // "Handboll: Sverige - Norge" is not the football match
        for (Item it : inTitle) {
            if (!airs(start, end, it.m) || women && !it.m.women || !fits(named, it)) continue;
            if (Teams.both(head, it.home, it.away)) out.add(new Evidence(it, EPG, Lang.t("TV guide: ") + title));
            else if (Teams.hit(head, it.home) == Teams.NAMED || Teams.hit(head, it.away) == Teams.NAMED) one.add(it);
        }
        if (!out.isEmpty()) return out;
        if (desc != null && !desc.isEmpty()) {
            if (desc.length() > 300) desc = desc.substring(0, 300);
            all = new Teams.Text(norm + " " + Util.normUncached(desc));
            Set<Item> inText = candidates(all);
            if (inTitle.isEmpty() && !inText.isEmpty()) named = Sport.named(title);
            for (Item it : inText) {
                if (!nearKickoff(start, it.m) || !fits(named, it) || it.away == null) continue;
                if (Teams.both(all, it.home, it.away)) out.add(new Evidence(it, EPG_TEXT, Lang.t("TV guide: ") + title));
            }
            if (!out.isEmpty()) return out;
        }
        // One team in the title is enough only when no other fixture fits as well.
        if (one.size() == 1 && nearKickoff(start, one.get(0).m)) {
            String type = Sport.typeOf(title, "");
            if (type != null && fits(type, one.get(0))) {
                out.add(new Evidence(one.get(0), ONE_TEAM, Lang.t("TV guide: ") + title));
                return out;
            }
        }
        Item only = null;
        String padded = " " + norm + " ", type = null;
        for (Item it : items) {
            if (it.league.length() < 4 || !nearKickoff(start, it.m) || !padded.contains(it.paddedLeague)) continue;
            if (type == null) {
                if (NAMES_FIXTURE.matcher(title == null ? "" : title).find()) return out;   // some other match
                if (MAGAZINE.matcher(norm).find()) return out;   // about the league, not a match
                type = Sport.typeOf(title, "");
                if (type == null) type = "other";   // fits() lets both through
            }
            if (!fits(type, it)) continue;
            if (only != null) return out;      // several matches in the league at that time: no proof
            only = it;
        }
        if (only != null) out.add(new Evidence(only, LEAGUE, Lang.t("TV guide: ") + title));
        return out;
    }

    private static final Pattern MAGAZINE = Pattern.compile(
            "netbusters|highlights|hojdpunkt|magasin|magazine|\\b(?:p?review|stories|classics?|legends|goals|world|years|repris|kronika|news|nyheter)\\b");
    private static final Pattern NAMES_FIXTURE = Pattern.compile("\\S\\s+(?:-|–|vs\\.?|v)\\s+\\S");

    private Set<Item> candidates(Teams.Text text) {
        Set<Item> out = new LinkedHashSet<>();
        for (String w : text.words) {
            List<Item> list = byWord.get(w);
            if (list != null) out.addAll(list);
        }
        return out;
    }

    private static boolean fits(String type, Item it) {
        return type == null || "other".equals(type) || it.sport == null || type.equals(it.sport);
    }

    /** On air at kick-off (a studio may start an hour early, a repeat starts later). */
    private static boolean airs(long start, long end, FootballFeed.Match m) {
        return start <= m.start + 30 * MIN && end > m.start + 15 * MIN;
    }

    private static boolean nearKickoff(long start, FootballFeed.Match m) {
        return start >= m.start - 35 * MIN && start <= m.start + 10 * MIN;
    }

    private void collectSuggestions(Models.Channel ch, String n, String country) {
        if (brandChannels.isEmpty() && dedicated.isEmpty()) return;
        if (NAMES_FIXTURE.matcher(ch.name).find()) return;
        String padded = " " + n + " ";
        for (Map.Entry<String, List<Models.Channel>> e : brandChannels.entrySet()) {
            if (padded.contains(" " + e.getKey() + " ")) offer(e.getValue(), ch, country);
        }
        for (Map.Entry<String, List<Models.Channel>> e : dedicated.entrySet()) {
            if (e.getValue().size() < 60 && Sport.dedicatedNorm(e.getKey(), n)) offer(e.getValue(), ch, country);
        }
    }

    /** A channel is visited again when more is known: list it once. */
    private void offer(List<Models.Channel> list, Models.Channel ch, String country) {
        if (list.size() >= 60) return;
        for (Models.Channel old : list) if (old.id.equals(ch.id)) return;
        list.add(ch);
        suggestedFrom.put(ch.id, country);
    }

    private void add(Item it, Models.Channel ch, int score, String why, Groups groups, String country) {
        Map<String, Hit> map = groups == null || groups.allowed(ch.group, it.sport) ? it.hits : it.outside;
        Hit old = map.get(ch.id);
        if (old == null) {
            old = new Hit(ch, score, why);
            map.put(ch.id, old);
        } else if (score > old.score) {
            old.score = score;
            old.why = why;
        }
        old.rank = Math.max(old.rank, rank(old.score, country, ch));
    }

    private Map<String, Integer> seen = java.util.Collections.emptyMap();

    /** Picture heights per channel id, measured by the player. */
    public void setSeen(Map<String, Integer> heights) { seen = heights; }

    /** Providers change what a channel sends from day to day: an older measurement says nothing. */
    static boolean stillTrue(long measuredAt, long now) { return Math.abs(now - measuredAt) < 12 * 3600_000L; }

    /** Sure hits first, then the viewer's countries in order, then the best picture. */
    private int rank(int score, String country, Models.Channel ch) {
        int at = order.indexOf(country);
        return (score >= US ? 2 : score >= LIKELY ? 1 : 0) * 1_000_000 + (at < 0 ? 0 : order.size() - at) * 10_000
                + quality(ch.name, seen.containsKey(ch.id) ? seen.get(ch.id) : 0) * 1000 + score;
    }

    /** Hits per match key, best first. A match nobody is believed to show gets suggestions. */
    public Map<String, List<Hit>> finish(Groups groups) {
        Map<String, List<Hit>> out = new HashMap<>();
        for (Item it : items) {
            List<Hit> list = new ArrayList<>(it.hits.values());
            if (best(list) < LIKELY && best(new ArrayList<>(it.outside.values())) >= LIKELY) {
                for (Hit h : it.outside.values()) list.add(outside(h));
            }
            if (best(list) < LIKELY) {
                Set<String> ids = new HashSet<>();
                for (Hit h : list) ids.add(h.channel.id);
                for (String b : it.brands) suggest(it, brandChannels.get(b), Lang.t("The broadcaster has several channels"), list, ids, groups);
                suggest(it, dedicated.get(it.sport), Lang.t("Often shows this sport"), list, ids, groups);
                if (list.isEmpty()) {   // nothing in the picked groups: the whole list counts
                    for (Hit h : it.outside.values()) { list.add(outside(h)); ids.add(h.channel.id); }
                    for (String b : it.brands) suggest(it, brandChannels.get(b), Lang.t("The broadcaster has several channels") + OUTSIDE, list, ids, null);
                    suggest(it, dedicated.get(it.sport), Lang.t("Often shows this sport") + OUTSIDE, list, ids, null);
                }
            } else {
                for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).score < LIKELY) list.remove(i);
            }
            if (list.isEmpty()) continue;
            Collections.sort(list, new Comparator<Hit>() {
                @Override public int compare(Hit a, Hit b) { return Integer.compare(b.rank, a.rank); }
            });
            out.put(it.m.key(), new ArrayList<>(list.subList(0, Math.min(MAX_HITS, list.size()))));
        }
        return out;
    }

    private static final String OUTSIDE = Lang.t("  ·  outside the selected groups");

    /** A copy: the resolver may be asked again when more channels have been seen. */
    private static Hit outside(Hit h) {
        Hit out = new Hit(h.channel, h.score, h.why + OUTSIDE);
        out.rank = h.rank;
        return out;
    }

    private static int best(List<Hit> list) {
        int best = 0;
        for (Hit h : list) best = Math.max(best, h.score);
        return best;
    }

    private void suggest(Item it, List<Models.Channel> from, String why, List<Hit> out,
                                Set<String> ids, Groups groups) {
        if (from == null) return;
        for (Models.Channel ch : from) {
            if (out.size() >= MAX_HITS) return;
            if (groups != null && !groups.allowed(ch.group, it.sport) || !ids.add(ch.id)) continue;
            Hit h = new Hit(ch, MAYBE, why);
            h.rank = rank(MAYBE, suggestedFrom.get(ch.id), ch);
            out.add(h);
        }
    }

    /** The picture the channel sent last time it was played (0 = never played), otherwise what its name says. */
    public static int quality(String name, int seen) {
        if (seen > 0) return seen >= 2000 ? 5 : seen >= 1000 ? 4 : seen >= 700 ? 3 : 0;
        String n = " " + Util.normUncached(name) + " ";
        if (n.contains(" 4k ") || n.contains(" uhd ") || n.contains(" 2160p ")) return 5;
        if (n.contains(" fhd ") || n.contains(" 1080p ") || n.contains(" raw ")) return 4;
        if (n.contains(" hd ") || n.contains(" 720p ")) return 3;
        return n.contains(" sd ") || n.contains(" low ") || n.contains(" lq ") ? 0 : 1;
    }

    private static final Map<String, String> COUNTRY = new LinkedHashMap<>();
    static {
        String[][] all = {{"se", "swe", "sweden", "sverige", "svenska", "swedish"},
                {"no", "nor", "norway", "norge"}, {"dk", "den", "denmark", "danmark"},
                {"fi", "fin", "finland", "suomi"}, {"us", "usa"}, {"ca", "canada"},
                {"uk", "gb", "britain", "england"}, {"de", "germany"}, {"nl", "netherlands"},
                {"fr", "france"}, {"es", "spain"}, {"it", "italy"}, {"pl", "poland", "polska", "polish"}, {"tr", "turkey"},
                {"pt", "portugal"}, {"ar", "arabic", "arab"}, {"au", "australia"}, {"br", "brazil"},
                {"gr", "greece"}, {"mx", "mexico"}, {"za", "south africa"}};
        for (String[] group : all) for (String w : group) COUNTRY.put(w, group[0]);
    }

    /** Distinct country codes in COUNTRY declaration order. */
    static List<String> countryOrder() {
        return new ArrayList<>(new LinkedHashSet<>(COUNTRY.values()));
    }

    /** Group lists: Swedish groups on top, so they are not a hundred presses down on a remote. */
    public static final Comparator<Models.Category> SWEDISH_FIRST = new Comparator<Models.Category>() {
        @Override public int compare(Models.Category a, Models.Category b) {
            String x = String.valueOf(a.name), y = String.valueOf(b.name);
            boolean sx = "se".equals(country(Util.norm(x), null)), sy = "se".equals(country(Util.norm(y), null));
            return sx != sy ? (sx ? -1 : 1) : x.compareToIgnoreCase(y);
        }
    };

    /** Country tag first or last in the channel name, else anywhere in the group name; "" = unknown. */
    static String country(String norm, String category) {
        String[] w = norm.split(" ");
        String c = COUNTRY.get(w[0]);
        if (c == null && w.length > 1) c = COUNTRY.get(w[w.length - 1]);
        if (c == null && category != null) {
            for (String part : Util.norm(category).split(" ")) {
                c = COUNTRY.get(part);
                if (c != null) break;
            }
        }
        return c == null ? "" : c;
    }

    // ---- time and date in event channel names ----------------------------------

    private static final Pattern TIME = Pattern.compile(
            "(?<![\\d:.])([01]?\\d|2[0-3])(?:[:.]([0-5]\\d))?\\s*([ap]m)?\\s*\\b(et|est|edt|uk|gmt|bst|cet|cest)?\\b",
            Pattern.CASE_INSENSITIVE);

    /** A clock time in the name within 45 minutes of kick-off, in the time zone the name states. */
    static boolean timeFits(String name, long start) {
        Matcher t = TIME.matcher(name);
        while (t.find()) {
            if (t.group(2) == null && t.group(3) == null) continue;   // a bare number is not a time
            int h = Integer.parseInt(t.group(1)), min = t.group(2) == null ? 0 : Integer.parseInt(t.group(2));
            if (t.group(3) != null) h = h % 12 + (t.group(3).toLowerCase(Locale.ROOT).startsWith("p") ? 12 : 0);
            String z = t.group(4) == null ? "" : t.group(4).toLowerCase(Locale.ROOT);
            TimeZone zone = z.startsWith("e") ? TimeZone.getTimeZone("America/New_York")
                    : z.startsWith("c") ? TimeZone.getTimeZone("Europe/Stockholm")
                    : !z.isEmpty() ? TimeZone.getTimeZone("Europe/London")
                    // "7:30 PM" without a zone is an American playlist.
                    : t.group(3) != null ? TimeZone.getTimeZone("America/New_York") : TimeZone.getDefault();
            Calendar cal = Calendar.getInstance(zone);
            cal.setTimeInMillis(start);
            int diff = Math.abs(cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE) - h * 60 - min);
            if (Math.min(diff, 1440 - diff) <= 45) return true;
        }
        return false;
    }

    /** Whole words only: "Ligue 1 Marseille" is not the first of March. */
    private static final String MONTHS = "(?:jan(?:uary|uari|uar|vier)?|feb(?:ruary|ruari|ruar)?|mar(?:ch|s|zo)?"
            + "|apr(?:il|ile)?|may|maj|jun[ei]?|jul[iy]?|aug(?:ust|usti)?|sep(?:t|tember|tembre)?"
            + "|o[ck]t(?:ober|obre)?|nov(?:ember|embre)?|de[cs](?:ember|embre)?)(?!\\p{L})";
    private static final Pattern DAY_MONTH = Pattern.compile(
            "\\b(\\d{1,2})(?:st|nd|rd|th|\\.)?\\s*(" + MONTHS + ")", Pattern.CASE_INSENSITIVE);
    private static final Pattern MONTH_DAY = Pattern.compile(
            "\\b(" + MONTHS + ")\\.?\\s*(\\d{1,2})\\b(?![:.])", Pattern.CASE_INSENSITIVE);
    private static final Pattern ISO = Pattern.compile("\\b20\\d\\d-(\\d\\d)-(\\d\\d)\\b");
    private static final Pattern SLASH = Pattern.compile("\\b(\\d{1,2})/(\\d{1,2})\\b");

    /** False when the name states another date than the match. */
    static boolean dayFits(String name, long start) {
        Matcher m = ISO.matcher(name);
        if (m.find()) return sameDay(start, num(m.group(2)), num(m.group(1)));
        m = DAY_MONTH.matcher(name);
        if (m.find()) return sameDay(start, num(m.group(1)), month(m.group(2)));
        m = MONTH_DAY.matcher(name);
        if (m.find()) return sameDay(start, num(m.group(2)), month(m.group(1)));
        m = SLASH.matcher(name);
        if (m.find()) {
            int a = num(m.group(1)), b = num(m.group(2));
            if ((a <= 31 && b >= 1 && b <= 12) || (a >= 1 && a <= 12 && b <= 31)) {
                return sameDay(start, a, b) || sameDay(start, b, a);
            }
        }
        return true;
    }

    private static int num(String s) { return Integer.parseInt(s); }

    private static int month(String s) {
        String[] en = {"jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"};
        String low = s.substring(0, 3).toLowerCase(Locale.ROOT);
        if (low.equals("maj")) return 5;
        if (low.equals("okt")) return 10;
        if (low.equals("des")) return 12;
        for (int i = 0; i < 12; i++) if (en[i].equals(low)) return i + 1;
        return 0;
    }

    /** Same date here, or in America where last night's game still carries yesterday's date. */
    private static boolean sameDay(long start, int day, int month) {
        for (TimeZone z : new TimeZone[]{TimeZone.getDefault(), TimeZone.getTimeZone("America/New_York")}) {
            Calendar cal = Calendar.getInstance(z);
            cal.setTimeInMillis(start);
            if (cal.get(Calendar.DAY_OF_MONTH) == day && cal.get(Calendar.MONTH) + 1 == month) return true;
        }
        return false;
    }
}
