package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sort keys and the country filter for Filmer/Serier. Same rules as Tizen's js/vodfilter.js: fix both. */
public final class VodFilter {
    private VodFilter() {}

    public static final int DEFAULT = 0, RATING = 1, YEAR = 2;
    public static final String OTHER = "other";

    /** Code, label, words in the group name (words of up to three letters must be upper case: "IT", not "it"). */
    private static final String[][] REGIONS = {
            {"se", Lang.t("Sweden"), "se swe sweden sverige svensk svenska svenskt swedish"},
            {"nordic", Lang.t("Nordics (all)"), "nordic nordics norden nordisk nordiska scandinavia scandinavian skandinavien skandinavisk skandinaviska"},
            {"uk", Lang.t("UK / English"), "uk gb en eng britain british england english engelsk engelska"},
            {"us", "USA", "us usa america american amerikansk amerikanska"},
            {"no", Lang.t("Norway"), "no nor norway norge norsk norska norwegian"},
            {"dk", Lang.t("Denmark"), "dk denmark danmark dansk danska danish"},
            {"fi", "Finland", "fi fin finland suomi finsk finska finnish"},
            {"is", Lang.t("Iceland"), "iceland icelandic"},
            {"ca", Lang.t("Canada"), "ca canada canadian"},
            {"de", Lang.t("Germany"), "de ger germany german deutsch deutschland tysk tyska"},
            {"nl", Lang.t("Netherlands"), "nl netherlands dutch nederland nederlands"},
            {"fr", Lang.t("France"), "fr fra france french francais franska"},
            {"es", Lang.t("Spain"), "es esp spain spanish espana espanol spanska"},
            {"it", Lang.t("Italy"), "it ita italy italian italia italiano italienska"},
            {"pl", Lang.t("Poland"), "pl pol poland polish polska polskie"},
            {"tr", Lang.t("Turkey"), "tr tur turkey turkish turk turkiye turkiska"},
            {"pt", "Portugal", "pt por portugal portuguese portugues"},
            {"ar", Lang.t("Arabic"), "ar ara arabic arab arabiska"},
            {"au", Lang.t("Australia"), "au aus australia australian"},
            {"br", Lang.t("Brazil"), "br bra brazil brasil brazilian"},
            {"gr", Lang.t("Greece"), "gr gre greece greek"},
            {"mx", Lang.t("Mexico"), "mx mexico mexican"},
            {"in", Lang.t("India"), "in ind india indian hindi bollywood"}};
    private static final Map<String, String> WORD = new HashMap<>();
    static {
        for (String[] r : REGIONS) for (String w : r[2].split(" ")) WORD.put(w, r[0]);
    }

    private static boolean nordic(String code) {
        return code.equals("se") || code.equals("no") || code.equals("dk") || code.equals("fi") || code.equals("is");
    }

    private static final Pattern ACCENTS = Pattern.compile("[\\u0300-\\u036f]");
    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z0-9]+");

    /** Country code of a group name, or {@link #OTHER}. */
    public static String region(String name) {
        if (name == null) return OTHER;
        String plain = ACCENTS.matcher(
                java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD)).replaceAll("");
        Matcher m = LATIN_WORD.matcher(plain);
        while (m.find()) {
            String w = m.group(), code = WORD.get(w.toLowerCase(java.util.Locale.ROOT));
            if (code == null || w.length() <= 3 && !w.equals(w.toUpperCase(java.util.Locale.ROOT))) continue;
            // "NEW IN CINEMA", "PELICULAS DE ACCION": a word between two words, not a country.
            if (COMMON.contains(" " + w + " ") && wordAt(plain, m.start() - 1, -1) && wordAt(plain, m.end(), 1)) continue;
            return code;
        }
        return OTHER;
    }

    private static final String COMMON = " IN DE NO IS IT ES AR EN US ";

    /** True when only spaces separate the position from the next word. */
    private static boolean wordAt(String s, int i, int step) {
        while (i >= 0 && i < s.length() && s.charAt(i) == ' ') i += step;
        return i >= 0 && i < s.length() && Character.isLetterOrDigit(s.charAt(i));
    }

    /** The countries found in the group names as {code, label}, Sweden first; empty when none is named. */
    public static List<String[]> options(List<Models.Category> cats) {
        Set<String> has = new LinkedHashSet<>();
        for (Models.Category cat : cats) {
            if (cat.id == null || cat.id.isEmpty()) continue;
            String r = region(cat.name);
            has.add(r);
            if (nordic(r) && !r.equals("se")) has.add("nordic");
        }
        List<String[]> out = new ArrayList<>();
        for (String[] r : REGIONS) if (has.contains(r[0])) out.add(new String[]{r[0], r[1]});
        if (has.contains(OTHER) && !out.isEmpty()) out.add(new String[]{OTHER, Lang.t("Others (no country)")});
        return out;
    }

    public static List<String> codes() {
        List<String> out = new ArrayList<>();
        for (String[] r : REGIONS) out.add(r[0]);
        return out;
    }

    public static String label(String code) {
        for (String[] r : REGIONS) if (r[0].equals(code)) return r[1];
        return code.toUpperCase(java.util.Locale.ROOT);
    }

    /** One country in the Live-TV folder list. */
    public static final class Folder {
        public final String id, name;
        public final List<Models.Category> cats = new ArrayList<>();
        Folder(String id, String name) { this.id = id; this.name = name; }
    }

    private static final Pattern PREFIX = Pattern.compile("^[^A-Za-z0-9]*([A-Z]{2,5})\\s*[|:\\]\\-\u2013\u2022]");

    /**
     * The groups sorted into countries, soccer and Sweden first; prefixes without a known country ("RO |") get
     * their own folder when several groups share them. Empty when the list is short or one country only.
     */
    public static List<Folder> folders(List<Models.Category> cats) { return folders(cats, false); }

    /**
     * The same for Movies and Series, but only the countries: groups that are in none ("TOP MOVIES",
     * "NETFLIX ASIA") are left out and shown as they are.
     */
    public static List<Folder> vodFolders(List<Models.Category> cats) { return folders(cats, true); }

    /** Languages of the subtitles, "(MULTI-SUBS EN)": not where the films are from. */
    private static final Pattern SUBS = Pattern.compile("[(\\[][^)\\]]*(?:SUB|MULTI)[^)\\]]*[)\\]]?", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOP = Pattern.compile("^[^A-Za-z0-9]*(?:4K\\W*)?TOP\\b", Pattern.CASE_INSENSITIVE);
    /** Short words before "|" or "-" that say something else than a country. */
    private static final String NOT_LANDS = " TOP VIP NEW HD FHD UHD SD TV VOD KIDS HBO MAX CAM HEVC HDR IMDB MULTI NF ";

    /** Providers have dozens of these ("SOCCER | SERIE A", "UK| SOCCER"): one folder in Live TV, whatever the country. */
    private static final Pattern SOCCER = Pattern.compile("\\bSOCCER\\b", Pattern.CASE_INSENSITIVE);

    private static List<Folder> folders(List<Models.Category> cats, boolean vod) {
        java.util.TreeMap<String, Folder> found = new java.util.TreeMap<>();
        for (Models.Category cat : cats) {
            String name = cat.name == null ? "" : cat.name;
            if (vod) {
                if (cat.id == null || cat.id.isEmpty() || TOP.matcher(name).find()) continue;
                name = SUBS.matcher(name).replaceAll(" ");
            }
            Matcher m = PREFIX.matcher(name);
            String prefix = m.find() ? m.group(1) : "", code = region(prefix);
            if (vod && NOT_LANDS.contains(" " + prefix + " ")) prefix = "";
            if (code.equals(OTHER)) code = region(name);
            String label = prefix;
            if (code.equals(OTHER) && !prefix.isEmpty()) code = "x" + prefix;
            if (!vod && SOCCER.matcher(name).find()) { code = "soccer"; label = "Soccer"; }
            Folder f = found.get(code);
            if (f == null) found.put(code, f = new Folder("land:" + code, label));
            f.cats.add(cat);
        }
        List<Folder> out = new ArrayList<>();
        Folder soccer = found.remove("soccer");
        if (soccer != null) out.add(soccer);
        for (String[] r : REGIONS) {
            Folder f = found.remove(r[0]);
            if (f == null) continue;
            Folder named = new Folder(f.id, r[1].replace(Lang.t(" (all)"), ""));
            named.cats.addAll(f.cats);
            out.add(named);
        }
        found.remove(OTHER);
        java.util.Set<Models.Category> placed = new java.util.HashSet<>();
        for (Folder f : found.values()) if (f.cats.size() > 1) out.add(f);
        for (Folder f : out) placed.addAll(f.cats);
        Folder rest = new Folder("land:" + OTHER, Lang.t("Others"));
        for (Models.Category cat : cats) if (!placed.contains(cat)) rest.cats.add(cat);
        if (vod) return cats.size() <= 8 || out.size() < 2 && rest.cats.size() < 2 ? new ArrayList<Folder>() : out;
        if (!rest.cats.isEmpty()) out.add(rest);
        return cats.size() <= 8 || out.size() < 2 ? new ArrayList<Folder>() : out;
    }

    /** The picked countries that exist in {@code cats}; empty = no filter. */
    public static Set<String> active(Set<String> picked, List<Models.Category> cats) {
        Set<String> on = new LinkedHashSet<>();
        if (picked.isEmpty()) return on;
        for (String[] o : options(cats)) if (picked.contains(o[0])) on.add(o[0]);
        return on;
    }

    public static boolean matches(Set<String> on, String name) {
        if (on.isEmpty()) return true;
        String r = region(name);
        return on.contains(r) || (on.contains("nordic") && nordic(r));
    }

    /** Rating 0-10. Exactly 10 is in practice a single vote and must not top the list. */
    public static double score(String rating) {
        if (rating == null) return 0;
        try {
            double v = Double.parseDouble(rating.trim().replace(',', '.'));
            if (v > 10 && v <= 100) v /= 10;
            return v > 0 && v < 10 ? v : 0;
        } catch (NumberFormatException e) { return 0; }
    }

    private static final Pattern DATE = Pattern.compile("((?:19|20)\\d\\d)(?:-(\\d\\d)-(\\d\\d))?");
    private static final Pattern IN_BRACKETS = Pattern.compile("[(\\[]((?:19|20)\\d\\d)[)\\]]");
    private static final Pattern AT_END = Pattern.compile("\\S.*[^\\d]((?:19|20)\\d\\d)\\s*$");

    /** Read once: this runs for every film of an import. */
    private static final int MAX_YEAR = Calendar.getInstance().get(Calendar.YEAR) + 1;

    private static boolean maybeYear(String s) { return s != null && (s.contains("19") || s.contains("20")); }

    /** yyyymmdd from the release date, else the year in the title; 0 = unknown. */
    public static int released(String date, String name) {
        int max = MAX_YEAR;
        Matcher m = maybeYear(date) ? DATE.matcher(date) : null;
        if (m != null && m.find() && num(m.group(1)) <= max) {
            return num(m.group(1)) * 10000 + num(m.group(2)) * 100 + num(m.group(3));
        }
        if (!maybeYear(name)) return 0;
        String s = name;
        int y = 0;
        m = IN_BRACKETS.matcher(s);
        while (m.find()) if (num(m.group(1)) <= max) y = num(m.group(1));
        if (y == 0) {
            m = AT_END.matcher(s);
            if (m.find() && num(m.group(1)) <= max) y = num(m.group(1));
        }
        return y * 10000;
    }

    private static int num(String s) { return s == null ? 0 : Integer.parseInt(s); }

    /** Compares two titles the way the database orders them (best / newest first). */
    static int compare(int sort, String ratingA, int releasedA, String ratingB, int releasedB) {
        int s = Double.compare(score(ratingB), score(ratingA)), r = Integer.compare(releasedB, releasedA);
        return sort == RATING ? (s != 0 ? s : r) : (r != 0 ? r : s);
    }

    public static void sortMovies(List<Models.Movie> list, final int sort) {
        if (sort == DEFAULT) return;
        java.util.Collections.sort(list, new java.util.Comparator<Models.Movie>() {
            @Override public int compare(Models.Movie a, Models.Movie b) {
                return VodFilter.compare(sort, a.rating, released(a.released, a.name), b.rating, released(b.released, b.name));
            }
        });
    }

    public static void sortSeries(List<Models.Series> list, final int sort) {
        if (sort == DEFAULT) return;
        java.util.Collections.sort(list, new java.util.Comparator<Models.Series>() {
            @Override public int compare(Models.Series a, Models.Series b) {
                return VodFilter.compare(sort, a.rating, released(a.released, a.name), b.rating, released(b.released, b.name));
            }
        });
    }
}
