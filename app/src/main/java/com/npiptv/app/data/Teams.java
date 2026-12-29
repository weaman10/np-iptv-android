package com.npiptv.app.data;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Recognises a team in free text (channel names, programme titles). Pure logic, no Android.
 * A distinctive word is enough ("Brighton"); words many clubs share ("Manchester", "Real",
 * "City") count only as the whole phrase, so Manchester United never hits Manchester City.
 */
final class Teams {
    private Teams() {}

    static final int NONE = 0, ABBREVIATED = 1, NAMED = 2;

    static final class Team {
        final List<String> strong = new ArrayList<>();
        /** Shared words in order; used only when the name has no distinctive word. */
        String phrase = "";
        /** "SWE", "LIV": three first letters of a one-word name. */
        String abbr = "";
        /** No teams in the fixture: two words of the event title are needed instead. */
        boolean event;

        boolean isEmpty() { return strong.isEmpty() && phrase.isEmpty(); }

        /** Words that must be looked up to find this team in a text. */
        List<String> indexWords() {
            List<String> out = new ArrayList<>(strong);
            if (!phrase.isEmpty()) out.add(phrase.split(" ")[0]);
            if (!abbr.isEmpty()) out.add(abbr);
            return out;
        }
    }

    /** A normalised text as canonical words. */
    static final class Text {
        final List<String> list;
        final Set<String> words;
        final String joined;
        Text(String norm) {
            list = canonical(norm);
            words = new HashSet<>(list);
            StringBuilder sb = new StringBuilder(" ");
            for (String w : list) sb.append(w).append(' ');
            joined = sb.toString();
        }
    }

    private static final Set<String> CLUB = set("fc", "cf", "afc", "ac", "as", "ss", "ssc", "sc", "sv",
            "tsv", "tsg", "vfb", "vfl", "fk", "nk", "hc", "hk", "ik", "if", "ff", "bk", "sk", "ifk", "gif", "bc",
            "ud", "cd", "rcd", "ca", "ec", "sd", "rc", "ogc", "losc", "de", "la", "le", "el", "the", "of",
            "and", "och", "club", "calcio", "women", "womens", "dam", "damer", "herr", "herrar", "men",
            "w", "u16", "u17", "u18", "u19", "u20", "u21", "u23", "j18", "j20", "live", "sport", "sports",
            "play", "ppv", "tv", "team", "vs", "v", "lag", "hockey", "fotboll", "football", "basket",
            "handboll", "landslag");

    private static final Set<String> SHARED = set("manchester", "madrid", "milan", "london", "moscow",
            "praha", "glasgow", "istanbul", "belgrade", "bucharest", "sofia", "stockholm", "goteborg",
            "kopenhamn", "munich", "paris", "rio", "buenos", "aires", "sheffield", "bristol", "dundee",
            "united", "city", "real", "sporting", "athletic", "atletico", "athletico", "inter", "racing",
            "union", "dynamo", "dinamo", "olympique", "olympic", "town", "county", "rovers", "wanderers",
            "albion", "west", "east", "north", "south", "borussia", "eintracht", "red", "white",
            "blue", "black", "star", "young", "boys", "bull", "santa", "saint", "san", "los", "new",
            "york", "angeles", "bay", "state", "golden", "deportivo", "nacional", "national",
            "universidad", "central", "royal", "american", "america", "great", "old", "park", "queens",
            "first", "all", "stars", "grand", "prix", "world", "cup", "open", "league", "liga", "tour",
            "final", "round", "race", "day", "republic");

    private static final String[][] PHRASES = {
            {" psg ", " paris saint germain "}, {" man u ", " manchester united "},
            {" ny ", " new york "}, {" la ", " los angeles "}, {" l a ", " los angeles "},
            {" united states ", " usa "}, {" south korea ", " sydkorea "},
            {" czech republic ", " tjeckien "}, {" great britain ", " storbritannien "},
            {" m gladbach ", " monchengladbach "}, {" d c ", " washington "},
            {" ifk helsinki ", " hifk "}, {" ifk helsingfors ", " hifk "},
    };

    private static final Map<String, String> ALIAS = new HashMap<>();
    static {
        String[][] same = {
                {"manchester", "man"}, {"united", "utd"}, {"inter", "internazionale"},
                {"wolverhampton", "wolves"}, {"tottenham", "spurs", "hotspur"},
                {"barcelona", "barca"}, {"juventus", "juve"}, {"atletico", "atleti"},
                {"munich", "munchen", "muenchen", "monachium"}, {"saint", "st"}, {"sheffield", "sheff"},
                {"nottingham", "nottm"}, {"monchengladbach", "gladbach", "moenchengladbach"},
                {"dortmund", "bvb"}, {"koln", "cologne", "koeln", "kolonia"}, {"goteborg", "gothenburg"},
                {"kopenhamn", "kobenhavn", "copenhagen", "koebenhavn", "kopenhaga"}, {"roma", "rome", "rzym"},
                {"napoli", "naples", "neapol"}, {"milan", "milano", "mediolan"}, {"torino", "turin", "turyn"},
                {"sevilla", "seville", "sewilla"}, {"praha", "prague", "prag", "praga"}, {"moscow", "moskva", "moskwa"},
                {"lisbon", "lisboa", "lissabon", "lizbona"}, {"marseille", "marseilles", "marsylia"}, {"lyon", "lyonnes", "lyonnais"},
                {"leverkusen", "bayer"}, {"frolunda", "froelunda"}, {"philadelphia", "philly"},
                {"minnesota", "minny"}, {"76ers", "sixers"},
                {"sverige", "sweden", "swe", "ruotsi", "szwecja"}, {"finland", "suomi", "finlandia"}, {"norge", "norway", "norwegia"},
                {"danmark", "denmark", "dania"}, {"tyskland", "germany", "deutschland", "niemcy"}, {"frankrike", "france", "francja"},
                {"spanien", "spain", "espana", "hiszpania"}, {"italien", "italy", "italia", "wlochy"},
                {"skottland", "scotland", "szkocja"}, {"irland", "ireland", "irlandia"}, {"island", "iceland", "islandia"},
                {"holland", "nederlanderna", "netherlands", "nederland", "holandia"}, {"belgien", "belgium", "belgia"},
                {"schweiz", "switzerland", "sui", "szwajcaria"}, {"osterrike", "austria"}, {"polen", "poland", "polska"},
                {"tjeckien", "czechia", "cze", "czechy"}, {"slovakien", "slovakia", "svk", "slowacja"},
                {"slovenien", "slovenia", "slowenia"}, {"kroatien", "croatia"}, {"serbien", "serbia"}, {"kroatien", "chorwacja"},
                {"england", "anglia"}, {"wales", "walia"}, {"japan", "japonia"}, {"madrid", "madryt"},
                {"olympiakos", "olympiacos"}, {"zagreb", "zagrzeb"}, {"plzen", "pilzno"}, {"kyiv", "kiev", "kijow"},
                {"brugge", "bruges", "brugia"}, {"strasbourg", "strasburg"}, {"levski", "lewski"},
                {"venezia", "venedig", "wenecja"}, {"belgrade", "belgrad"}, {"bucharest", "bukareszt"},
                {"ungern", "hungary", "wegry"}, {"rumanien", "romania", "rumunia"}, {"bulgarien", "bulgaria"},
                {"grekland", "greece", "grecja"}, {"turkiet", "turkey", "turkiye", "turcja"}, {"ryssland", "russia", "rosja"},
                {"ukraina", "ukraine"}, {"lettland", "latvia", "lotwa"}, {"litauen", "lithuania", "litwa"},
                {"estland", "estonia"}, {"kanada", "canada"}, {"stockholm", "sztokholm"}, {"brasilien", "brazil", "brasil", "brazylia"},
                {"mexiko", "mexico", "meksyk"}, {"kina", "china", "chiny"}, {"australien", "australia"},
                {"marocko", "morocco", "maroko"}, {"egypten", "egypt", "egipt"}, {"kazakstan", "kazakhstan", "kazachstan"},
                {"kroatien", "croatia"}, {"portugal", "por", "portugalia"}, {"argentina", "arg", "argentyna"},
        };
        for (String[] group : same) for (String w : group) ALIAS.put(w, group[0]);
    }

    /** Three letters that are also ordinary words or common tags. */
    private static final Set<String> NOT_ABBR = set("man", "new", "san", "los", "rea", "bar", "int",
            "spo", "wes", "sai", "den", "for", "sta", "eng", "eur", "mot", "the", "vip", "liv");

    private static Set<String> set(String... v) { return new HashSet<>(Arrays.asList(v)); }

    /** Canonical words: aliases resolved, plural/genitive s removed ("Djurgårdens" = "Djurgården"). */
    static List<String> canonical(String norm) {
        String s = " " + norm + " ";
        for (String[] p : PHRASES) if (s.contains(p[0])) s = s.replace(p[0], p[1]);
        List<String> out = new ArrayList<>();
        for (String w : s.trim().split(" ")) if (!w.isEmpty()) out.add(canon(w));
        return out;
    }

    private static String canon(String w) {
        String a = ALIAS.get(w);
        if (a == null && w.length() >= 5 && w.endsWith("s")) a = ALIAS.get(w.substring(0, w.length() - 1));
        if (a != null) w = a;
        return w.length() >= 6 && w.endsWith("s") && !w.endsWith("ss") ? w.substring(0, w.length() - 1) : w;
    }

    private static final Set<String> SHARED_CANON = new HashSet<>();
    static { for (String w : SHARED) SHARED_CANON.add(canon(w)); }

    static Team of(String name) {
        Team t = new Team();
        LinkedHashSet<String> shared = new LinkedHashSet<>();
        String norm = Util.normUncached(name);
        // "LA" is a city here but an article in "Real Sociedad de la..." - both end up shared.
        for (String w : canonical(norm)) {
            if (CLUB.contains(w) || w.length() < 3 || w.matches("\\d+")) continue;
            if (SHARED_CANON.contains(w)) shared.add(w);
            else if (!t.strong.contains(w)) t.strong.add(w);
        }
        if (t.strong.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String w : shared) sb.append(sb.length() == 0 ? "" : " ").append(w);
            t.phrase = sb.toString();
        }
        String[] raw = norm.split(" ");
        if (raw.length == 1 && raw[0].length() >= 5 && !NOT_ABBR.contains(raw[0].substring(0, 3))) {
            t.abbr = raw[0].substring(0, 3);
        }
        return t;
    }

    /** Shared by many events (canon form): "World Series" is both Muay Thai and mountain bike. */
    private static final java.util.Set<String> EVENT_COMMON = new java.util.HashSet<>(
            java.util.Arrays.asList("world", "serie", "season", "championship"));

    /** An event without teams ("Formel 1 Belgiens GP", "Darts-VM"). */
    static Team event(String title) {
        Team t = new Team();
        t.event = true;
        for (String w : canonical(Util.normUncached(title))) {
            if (w.length() >= 3 && !CLUB.contains(w) && !w.matches("\\d+") && !t.strong.contains(w)) t.strong.add(w);
        }
        return t;
    }

    static int hit(Text text, Team t) {
        if (t == null) return NONE;      // an event has no away team
        if (t.event) {
            int hits = 0, own = 0, ownHits = 0;
            for (String w : t.strong) {
                boolean special = !EVENT_COMMON.contains(w), found = text.words.contains(w);
                if (special) own++;
                if (found) hits++;
                if (found && special) ownHits++;
            }
            if (own > 0 && ownHits == 0) return NONE;
            return hits >= Math.min(2, Math.max(1, t.strong.size())) ? NAMED : NONE;
        }
        for (String w : t.strong) if (text.words.contains(w)) return NAMED;
        if (!t.phrase.isEmpty() && text.joined.contains(" " + t.phrase + " ")) return NAMED;
        if (!t.abbr.isEmpty() && text.words.contains(t.abbr)) return ABBREVIATED;
        return NONE;
    }

    /** Both teams are in the text; short forms only next to a full name or as "SWE - FIN". */
    static boolean both(Text text, Team home, Team away) {
        int h = hit(text, home), a = away == null ? NAMED : hit(text, away);
        if (h == NONE || a == NONE) return false;
        if (h == NAMED || a == NAMED) return h + a > NAMED || away == null;
        for (String sep : new String[]{" ", " v ", " vs "}) {
            if (text.joined.contains(" " + home.abbr + sep + away.abbr + " ")
                    || text.joined.contains(" " + away.abbr + sep + home.abbr + " ")) return true;
        }
        return false;
    }
}
