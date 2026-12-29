package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.util.Locale;

/** Sport classification for the sport guide. */
public final class Sport {
    private Sport() {}

    public static final String[] IDS = {
            "all", "football", "hockey", "basket", "tennis", "motorsport",
            "golf", "handball", "amfootball", "boxing", "other",
            "bandy", "innebandy", "futsal", "friidrott", "rugby", "darts",
            "cykel", "vintersport", "hastsport", "trav", "simning"
    };

    public static String label(String id) {
        if ("football".equals(id)) return Lang.t("Football");
        if ("hockey".equals(id)) return Lang.t("Ice hockey");
        if ("basket".equals(id)) return Lang.t("Basketball");
        if ("tennis".equals(id)) return "Tennis";
        if ("motorsport".equals(id)) return Lang.t("Motorsport");
        if ("golf".equals(id)) return "Golf";
        if ("handball".equals(id)) return Lang.t("Handball");
        if ("amfootball".equals(id)) return Lang.t("Am. football");
        if ("boxing".equals(id)) return Lang.t("Boxing/MMA");
        if ("other".equals(id)) return Lang.t("Other sports");
        if ("bandy".equals(id)) return "Bandy";
        if ("innebandy".equals(id)) return Lang.t("Floorball");
        if ("futsal".equals(id)) return "Futsal";
        if ("friidrott".equals(id)) return Lang.t("Athletics");
        if ("rugby".equals(id)) return "Rugby";
        if ("darts".equals(id)) return Lang.t("Darts");
        if ("cykel".equals(id)) return Lang.t("Cycling");
        if ("vintersport".equals(id)) return Lang.t("Winter sports");
        if ("hastsport".equals(id)) return Lang.t("Equestrian");
        if ("trav".equals(id)) return Lang.t("Harness racing");
        if ("simning".equals(id)) return Lang.t("Swimming");
        return Lang.t("All sports");
    }

    /** The word after a number of channels. */
    public static String channelWord(String id, int n) {
        if ("all".equals(id) || "other".equals(id)) return Lang.n(n, "sports channels");
        if ("football".equals(id)) return Lang.n(n, "football channels");
        if ("hockey".equals(id)) return Lang.n(n, "ice hockey channels");
        if ("basket".equals(id)) return Lang.n(n, "basketball channels");
        if ("tennis".equals(id)) return Lang.n(n, "tennis channels");
        if ("motorsport".equals(id)) return Lang.n(n, "motorsport channels");
        if ("golf".equals(id)) return Lang.n(n, "golf channels");
        if ("handball".equals(id)) return Lang.n(n, "handball channels");
        if ("amfootball".equals(id)) return Lang.n(n, "American football channels");
        if ("boxing".equals(id)) return Lang.n(n, "boxing channels");
        if ("bandy".equals(id)) return Lang.n(n, "bandy channels");
        if ("innebandy".equals(id)) return Lang.n(n, "floorball channels");
        if ("futsal".equals(id)) return Lang.n(n, "futsal channels");
        if ("friidrott".equals(id)) return Lang.n(n, "athletics channels");
        if ("rugby".equals(id)) return Lang.n(n, "rugby channels");
        if ("darts".equals(id)) return Lang.n(n, "darts channels");
        if ("cykel".equals(id)) return Lang.n(n, "cycling channels");
        if ("vintersport".equals(id)) return Lang.n(n, "winter sports channels");
        if ("hastsport".equals(id)) return Lang.n(n, "equestrian channels");
        if ("trav".equals(id)) return Lang.n(n, "harness racing channels");
        if ("simning".equals(id)) return Lang.n(n, "swimming channels");
        return Lang.n(n, "sports channels");
    }

    /** tvmatchen.nu sportId per section. */
    public static int feedId(String id) {
        if ("football".equals(id)) return 1;
        if ("hockey".equals(id)) return 2;
        if ("amfootball".equals(id)) return 4;
        if ("basket".equals(id)) return 5;
        if ("handball".equals(id)) return 7;
        if ("tennis".equals(id)) return 16;
        if ("golf".equals(id)) return 17;
        if ("other".equals(id)) return 19;
        if ("boxing".equals(id)) return 28;
        if ("motorsport".equals(id)) return 29;
        if ("bandy".equals(id)) return 14;
        if ("innebandy".equals(id)) return 12;
        if ("futsal".equals(id)) return 13;
        if ("friidrott".equals(id)) return 15;
        if ("rugby".equals(id)) return 8;
        if ("darts".equals(id)) return 18;
        if ("cykel".equals(id)) return 31;
        if ("vintersport".equals(id)) return 32;
        if ("hastsport".equals(id)) return 35;
        if ("trav".equals(id)) return 36;
        if ("simning".equals(id)) return 37;
        if ("all".equals(id)) return 1;
        return 0;
    }

    /** Channels dedicated to one sport, used as a fallback when EPG has no match. */
    public static boolean dedicatedChannel(String sport, String name) {
        return dedicatedNorm(sport, norm(name == null ? "" : name));
    }

    /** Same, for a name that is already normalised. */
    static boolean dedicatedNorm(String sport, String n) {
        if (n.isEmpty() || sport == null) return false;
        if ("basket".equals(sport)) return contains(n, "nba", "euroleague", "basket", "ncaa");
        if ("amfootball".equals(sport)) return contains(n, "nfl", "redzone", "american football",
                "ncaa football");
        if ("tennis".equals(sport)) return contains(n, "tennis", "atp", "wta");
        if ("golf".equals(sport)) return contains(n, "golf", "pga", "dp world");
        if ("handball".equals(sport)) return contains(n, "handball", "ehf");
        if ("boxing".equals(sport)) return contains(n, "ufc", "boxing", "fight", "mma", "dazn");
        if ("motorsport".equals(sport)) return contains(n, "f1", "formula", "motogp",
                "nascar", "indycar", "motorsport", "motor");
        if ("other".equals(sport)) return contains(n, "eurosport", "sky sports", "dazn");
        if ("bandy".equals(sport)) return contains(n, "bandy");
        if ("innebandy".equals(sport)) return contains(n, "innebandy", "floorball");
        if ("futsal".equals(sport)) return contains(n, "futsal");
        if ("friidrott".equals(sport)) return contains(n, "friidrott", "athletics");
        if ("rugby".equals(sport)) return contains(n, "rugby");
        if ("darts".equals(sport)) return contains(n, "darts", "pdc");
        if ("cykel".equals(sport)) return contains(n, "cykel", "cycling", "eurosport");
        if ("vintersport".equals(sport)) return contains(n, "vinter", "skidor", "eurosport");
        if ("hastsport".equals(sport)) return contains(n, "hast", "trav", "ridsport");
        if ("trav".equals(sport)) return contains(n, "trav", "atg");
        if ("simning".equals(sport)) return contains(n, "simning", "swimming");
        return false;
    }

    public static String fromFeedId(int feedId) {
        if (feedId == 1) return "football";
        if (feedId == 2) return "hockey";
        if (feedId == 4) return "amfootball";
        if (feedId == 5) return "basket";
        if (feedId == 7) return "handball";
        if (feedId == 16) return "tennis";
        if (feedId == 17) return "golf";
        if (feedId == 19) return "other";
        if (feedId == 28) return "boxing";
        if (feedId == 29) return "motorsport";
        if (feedId == 14) return "bandy";
        if (feedId == 12) return "innebandy";
        if (feedId == 13) return "futsal";
        if (feedId == 15) return "friidrott";
        if (feedId == 8) return "rugby";
        if (feedId == 18) return "darts";
        if (feedId == 31) return "cykel";
        if (feedId == 32) return "vintersport";
        if (feedId == 35) return "hastsport";
        if (feedId == 36) return "trav";
        if (feedId == 37) return "simning";
        return null;
    }

    /** tvprogramidag.se discipline slug for a section. */
    public static String tvDiscipline(String sport) {
        if ("football".equals(sport)) return "fotboll";
        if ("hockey".equals(sport)) return "ishockey";
        if ("basket".equals(sport)) return "basket";
        if ("tennis".equals(sport)) return "tennis";
        if ("golf".equals(sport)) return "golf";
        if ("motorsport".equals(sport)) return "motorsport";
        if ("handball".equals(sport)) return "handboll";
        if ("boxing".equals(sport)) return "kampsport";
        if ("friidrott".equals(sport)) return "friidrott";
        if ("cykel".equals(sport)) return "cykel";
        if ("vintersport".equals(sport)) return "vintersport";
        if ("hastsport".equals(sport) || "trav".equals(sport)) return "hastsport";
        return "";
    }

    public static String typeOf(String title, String description) {
        String s = norm(title + " " + description);
        if (s.isEmpty()) return null;
        // The title decides before the description, and a named sport before club/league
        // names: "Bundesliga Håndbold" and "NHL: Rangers" are not football.
        String named = namedSport(norm(title));
        if (named == null && !Football.isFootball(title, "")) named = namedSport(s);
        if (named != null) return named;
        if (Football.isFootball(title, description)) return "football";
        if (contains(s, "sport", "sports", "olympiska", "olympics", "vm", "world championship",
                "eurosport", "sportkanalen")) return "other";
        return null;
    }

    /** The sport a title says in so many words; null when only the teams could tell. */
    static String named(String title) { return namedSport(norm(title)); }

    private static String namedSport(String s) {
        if (s.isEmpty()) return null;
        if (contains(s, "ishockey", "hockey", "nhl", "shl", "liiga", "khl", "allsvenskan hockey",
                "champions hockey", "hockeyallsvenskan", "sdhl", "hokej")) return "hockey";
        if (contains(s, "basket", "basketball", "nba", "euroleague", "eurobasket", "wnba", "basketligan", "koszykowka")) return "basket";
        if (contains(s, "tennis", "atp", "wta", "wimbledon", "roland garros", "us open tennis",
                "australian open", "tenis")) return "tennis";
        if (contains(s, "formel 1", "formula 1", "f1", "motogp", "nascar", "rally", "wrc",
                "indycar", "supercars", "speedway", "zuzel")) return "motorsport";
        if (contains(s, "golf", "pga", "lpga", "ryder cup", "dp world tour")) return "golf";
        if (contains(s, "handboll", "handball", "handbold", "handbal", "handbollsligan", "ehf", "pilka reczna")) return "handball";
        if (contains(s, "nfl", "american football", "amerikansk fotboll", "super bowl", "ncaa football", "futbol amerykanski"))
            return "amfootball";
        if (contains(s, "boxning", "boxing", "mma", "ufc", "bellator", "kickboxning", "boks")) return "boxing";
        if (contains(s, "bandy", "elitserien bandy")) return "bandy";
        if (contains(s, "innebandy", "floorball", "ssl innebandy")) return "innebandy";
        if (contains(s, "futsal")) return "futsal";
        if (contains(s, "friidrott", "athletics", "diamond league", "lekkoatletyka")) return "friidrott";
        if (contains(s, "rugby")) return "rugby";
        if (contains(s, "darts", "pdc")) return "darts";
        if (contains(s, "cykel", "cycling", "tour de france", "vuelta", "giro", "kolarstwo")) return "cykel";
        if (contains(s, "skidor", "skidskytte", "alpint", "langdskidor", "vintersport",
                "skridskor", "backhoppning", "slalom", "storslalom", "super g", "langdakning", "biathlon", "skoki narciarskie", "biegi narciarskie", "narciarstwo")) return "vintersport";
        if (contains(s, "hast", "ridsport", "hoppning", "galopp")) return "hastsport";
        if (contains(s, "trav", "atg")) return "trav";
        if (contains(s, "simning", "swimming")) return "simning";
        return null;
    }

    /** Classification from category/channel names when EPG is missing. */
    public static String typeFromText(String text) {
        String s = norm(text);
        if (s.isEmpty()) return null;
        if (contains(s, "nfl", "am football", "american football", "amerikansk fotboll")) return "amfootball";
        if (contains(s, "fotboll", "football", "soccer")) return "football";
        if (contains(s, "hockey", "ishockey", "nhl", "shl")) return "hockey";
        if (contains(s, "basket", "basketball", "nba")) return "basket";
        if (contains(s, "tennis")) return "tennis";
        if (contains(s, "motor", "formel", "f1")) return "motorsport";
        if (contains(s, "golf")) return "golf";
        if (contains(s, "handboll", "handball")) return "handball";
        if (contains(s, "boxning", "boxing", "mma", "ufc")) return "boxing";
        if (contains(s, "bandy")) return "bandy";
        if (contains(s, "innebandy", "floorball")) return "innebandy";
        if (contains(s, "futsal")) return "futsal";
        if (contains(s, "friidrott", "athletics")) return "friidrott";
        if (contains(s, "rugby")) return "rugby";
        if (contains(s, "darts", "pdc")) return "darts";
        if (contains(s, "cykel", "cycling")) return "cykel";
        if (contains(s, "skidor", "skidskytte", "alpint", "vintersport")) return "vintersport";
        if (contains(s, "hast", "ridsport", "trav")) return "hastsport";
        if (contains(s, "simning", "swimming")) return "simning";
        if (contains(s, "sport", "sports", "v sport", "viaplay sport", "c more sport",
                "tv4 sport", "eurosport", "dazn", "espn", "sky sports", "bein sport",
                "premier sports", "match sport")) return "other";
        return null;
    }

    public static String channelSport(Models.Channel ch, String category, Epg epg, long now) {
        String base = typeFromText(category);
        if (base == null) base = typeFromText(ch.name);
        if (base != null && !"other".equals(base)) return base;
        if (epg != null && epg.isLoaded() && epg.hasExact(ch)) {
            Models.Program current = epg.now(ch);
            if (current != null) {
                String type = typeOf(current.title, current.desc);
                if (type != null) return type;
            }
            Models.Program next = epg.next(ch);
            if (next != null && next.start - now <= 2 * 3600000L) {
                return typeOf(next.title, next.desc);
            }
        }
        return base;
    }

    private static boolean contains(String haystack, String... needles) {
        for (String n : needles) {
            if (n.contains(" ")) {
                if (haystack.contains(n)) return true;
            } else if (haystack.equals(n) || haystack.startsWith(n + " ")
                    || haystack.endsWith(" " + n) || haystack.contains(" " + n + " ")) {
                return true;
            }
        }
        return false;
    }

    private static String norm(String s) {
        return Util.norm(s == null ? "" : s.toLowerCase(Locale.ROOT));
    }
}
