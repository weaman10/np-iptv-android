package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.util.Locale;

/** Small heuristic detector for football programmes in EPG titles/descriptions. */
public final class Football {
    private Football() {}

    private static final String[] GENERIC = {
            "fotboll", "football", "soccer", "fotbollsmatchen"
    };

    private static final String[] COMPETITIONS = {
            "champions league", "uefa champions", "europa league", "conference league",
            "premier league", "la liga", "serie a", "bundesliga", "ligue 1", "eredivisie",
            "allsvenskan", "superettan", "mls", "liga mx", "brasileirao", "libertadores",
            "europamasterskap", "european championship", "copa america",
            "copa del rey", "fa cup", "carabao cup", "dfb pokal", "coppa italia",
            "coupe de france", "svenska cupen", "championship", "league one", "eliteserien",
            "veikkausliiga", "superligaen", "sporting lisbon", "saudi pro league"
    };

    private static final String[] CLUBS = {
            "real madrid", "barcelona", "atletico madrid", "atletico", "sevilla", "valencia",
            "manchester united", "man utd", "manchester city", "man city", "liverpool",
            "arsenal", "chelsea",
            "tottenham", "newcastle", "aston villa", "west ham", "everton", "leeds",
            "bayern munchen", "bayern", "borussia dortmund", "dortmund", "rb leipzig",
            "barca", "atleti", "juve",
            "bayer leverkusen", "juventus", "inter milan", "internazionale", "ac milan",
            "napoli", "roma", "lazio", "paris saint germain", "psg", "marseille", "monaco",
            "ajax", "psv", "feyenoord", "benfica", "porto", "sporting cp", "celtic", "rangers",
            "galatasaray", "fenerbahce", "besiktas", "flamengo", "palmeiras", "boca juniors",
            "river plate", "aik", "djurgarden", "djurgardens", "hammarby", "ifk goteborg",
            "goteborg", "malmo ff", "malmo", "hacken", "norrkoping", "elfsborg", "orebro",
            "mjallby", "sirius", "varberg", "degerfors", "halmstad", "varnamo", "gais",
            "ostersund", "sundsvall", "brommapojkarna", "ik brage", "orgryte"
    };

    private static final String[] BIG = {
            "champions league", "uefa champions", "world cup", "vm", "europamasterskap",
            "european championship", "copa america", "libertadores", "derby", "clasico",
            "superclasico", "final", "semifinal", "kvartsfinal", "quarterfinal"
    };

    public static boolean isFootball(String title, String description) {
        String s = norm(title + " " + description);
        // Whole words: "roma" must not hit "romantik", nor "mls" some other word.
        for (String g : GENERIC) if (word(s, g)) return true;
        for (String comp : COMPETITIONS) if (word(s, comp)) return true;
        for (String club : CLUBS) if (word(s, club)) return true;
        return false;
    }

    /** Higher = bigger match. 0 means not football. */
    public static int importance(String title, String description) {
        String s = norm(title + " " + description);
        if (!isFootball(title, description)) return 0;
        int score = 20; // generic football
        if (s.contains("champions league") || s.contains("uefa champions")) score = 100;
        else if (s.contains("world cup") || word(s, "vm")) score = 95;
        else if (s.contains("premier league")) score = 90;
        else if (s.contains("europa league")) score = 88;
        else if (s.contains("la liga")) score = 85;
        else if (s.contains("serie a")) score = 84;
        else if (s.contains("bundesliga")) score = 83;
        else if (s.contains("ligue 1")) score = 80;
        else if (s.contains("europamasterskap") || s.contains("european championship")
                || word(s, "em")) score = 86;
        else if (s.contains("copa america")) score = 82;
        else if (s.contains("libertadores")) score = 78;
        else if (s.contains("allsvenskan")) score = 66;
        else if (s.contains("superettan")) score = 46;
        else if (s.contains("mls") || s.contains("liga mx") || s.contains("brasileirao")) score = 56;
        else if (s.contains("fa cup")) score = 74;

        for (String b : BIG) if (s.contains(b)) score += 14;
        if (s.contains("derby") || s.contains("clasico")) score += 18;
        if (s.contains("final")) score += 12;
        for (String club : new String[]{"real madrid", "barcelona", "manchester united",
                "manchester city", "liverpool", "arsenal", "chelsea", "bayern", "juventus",
                "psg", "aik", "hammarby", "malmo ff", "ifk goteborg"}) {
            if (s.contains(club)) score += 8;
        }
        return score;
    }

    /** Human readable competition label for the match card. */
    public static String tag(String title, String description) {
        String s = norm(title + " " + description);
        if (s.contains("champions league") || s.contains("uefa champions")) return "CHAMPIONS LEAGUE";
        if (s.contains("world cup") || word(s, "vm")) return "VM";
        if (s.contains("europa league")) return "EUROPA LEAGUE";
        if (s.contains("premier league")) return "PREMIER LEAGUE";
        if (s.contains("la liga")) return "LA LIGA";
        if (s.contains("serie a")) return "SERIE A";
        if (s.contains("bundesliga")) return "BUNDESLIGA";
        if (s.contains("ligue 1")) return "LIGUE 1";
        if (s.contains("allsvenskan")) return "ALLSVENSKAN";
        if (s.contains("superettan")) return "SUPERETTAN";
        if (s.contains("europamasterskap") || s.contains("european championship") || word(s, "em"))
            return "EM";
        if (s.contains("fa cup")) return "FA CUP";
        if (s.contains("copa")) return "COPA";
        if (s.contains("derby") || s.contains("clasico")) return "DERBY";
        return Lang.t("FOOTBALL");
    }

    private static boolean word(String haystack, String word) {
        return haystack.equals(word) || haystack.startsWith(word + " ")
                || haystack.endsWith(" " + word) || haystack.contains(" " + word + " ");
    }

    private static String norm(String s) {
        return Util.norm(s == null ? "" : s.toLowerCase(Locale.ROOT));
    }
}
