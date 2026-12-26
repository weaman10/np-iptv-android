package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The same film in several versions, and films that belong together, told by the provider's names.
 * Same rules as Tizen's js/titles.js: fix both.
 */
public final class Titles {
    private Titles() {}

    private static final String TAG = "(?:4K|UHD|FHD|HD|SD|3D|HDR|HEVC|CAM|MULTI|NF|AMZ|AMZN|HBO|VIP|DUB|SUB|VOST|VOSTFR|EX-YU|NORDIC"
            + "|EN|ENG|SE|SWE|NO|NOR|DK|DEN|FI|FIN|UK|US|DE|GER|NL|FR|ES|ESP|IT|ITA|PL|TR|PT|AR|AU|BR|GR|MX|IN|RO|RU|AL|LAT)";
    /** "|SE|", "4K - ", "EN: ", "[UK]". Before a bar any short code counts, otherwise only known ones: "300: Rise of…". */
    private static final Pattern PREFIX = Pattern.compile("^\\s*(?:[\\[(|]\\s*(" + TAG + ")\\s*[\\])|]|\\|?\\s*([A-Z0-9+\\-]{2,6})\\s*\\||("
            + TAG + ")\\s*(?::|[\\-\\u2013]\\s))[\\s\\-:|\\u2013]*(?=\\S)");
    private static final Pattern BRACKET = Pattern.compile("(?<=\\S)\\s*[(\\[]([^)\\]]*)[)\\]]");
    private static final Pattern TECH = Pattern.compile(
            "(?i)(?<![\\p{L}\\p{N}])(?:4k|uhd|fhd|hdr10\\+?|hdr|hevc|[hx]\\.?26[45]|2160p|1080p|720p|480p|dolby ?vision|blu-?ray|web-?dl|webrip)(?![\\p{L}\\p{N}])");
    /** Could be words of the title, so only at the end. */
    private static final Pattern TAIL = Pattern.compile("\\s+(?:HD|SD|3D|CAM|MULTI|NORDIC|SWESUB|SUB|DUB|(?:SE|SWE|EN|ENG|NO|DK|FI)(?:[ .-]?SUBS?)?)\\s*$");

    private static final String[][] LABELS = {
            {"(4K|UHD|2160P)", "4K"}, {"(FHD|1080P)", "Full HD"}, {"(HD|720P)", "HD"}, {"(SD|480P)", "SD"}, {"(CAM)", "CAM"},
            {"(3D)", "3D"}, {"(DOLBY ?VISION)", "Dolby Vision"}, {"(HDR10\\+?|HDR)", "HDR"}, {"(HEVC|[HX]\\.?265)", "HEVC"},
            {"(NORDIC)", Lang.t("Nordic")}, {"(MULTI)", Lang.t("Multi-language")}, {"(SWESUB|SE[ .-]?SUBS?|SWE[ .-]?SUBS?)", Lang.t("Swedish subtitles")}};
    private static final Pattern[] LABEL = new Pattern[LABELS.length];
    static {
        for (int i = 0; i < LABEL.length; i++) {
            LABEL[i] = Pattern.compile("(?<![\\p{L}\\p{N}])" + LABELS[i][0] + "(?![\\p{L}\\p{N}])");
        }
    }

    /** The title alone: "|SE| Dune (2021) [4K]" -> "Dune". */
    public static String title(String name) {
        String s = name == null ? "" : name.trim();
        int year = VodFilter.released("", s) / 10000;
        s = PREFIX.matcher(s).replaceFirst("");
        s = PREFIX.matcher(s).replaceFirst("");
        s = TECH.matcher(BRACKET.matcher(s).replaceAll(" ")).replaceAll(" ");
        for (String before = null; !s.equals(before); ) {
            before = s;
            s = TAIL.matcher(s).replaceFirst("");
            if (year > 0) s = s.replaceFirst("(?<=\\S)[\\s\\-|,.]+" + year + "\\s*$", "");
            s = s.replaceAll("[\\s\\-|:,_\\u2013]+$", "");
        }
        s = s.replaceAll("\\s+", " ").trim();
        return Util.normUncached(s).isEmpty() ? (name == null ? "" : name.trim()) : s;
    }

    /** "Serie - S01E02 - Namnet" -> "Namnet": the series and the number are already shown. */
    public static String episode(String title) {
        return title == null ? "" : title.replaceFirst("(?i)^(?:.*\\W)?S\\d{1,2}\\s?E\\d{1,3}\\b[\\s:.–-]*", "").trim();
    }

    private static String norm(String title) { return Util.normUncached(title.replace("&", " and ")); }

    private static int when(Models.Movie m) { return m.when > 0 ? m.when : VodFilter.released(m.released, m.name); }

    /** Equal for versions of the same film. A remake has another year and stays apart. */
    public static String key(Models.Movie m) {
        if (m.titleKey == null) m.titleKey = norm(title(m.name)) + "|" + when(m) / 10000;
        return m.titleKey;
    }

    /** What sets this version apart: "SE · 4K · HDR", "" when the name says nothing. */
    public static String label(String name) {
        Set<String> out = new LinkedHashSet<>();
        String s = name == null ? "" : name.trim();
        Matcher m = PREFIX.matcher(s);
        if (m.find()) {
            String code = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
            boolean known = false;
            for (Pattern p : LABEL) known |= p.matcher(code).find();
            if (!known) out.add(code);
        }
        String upper = s.toUpperCase(Locale.ROOT), title = title(s).toUpperCase(Locale.ROOT);
        for (int i = 0; i < LABEL.length; i++) {
            if (LABEL[i].matcher(upper).find() && !LABEL[i].matcher(title).find()) out.add(LABELS[i][1]);
        }
        Matcher b = BRACKET.matcher(s);
        while (b.find()) {
            String x = b.group(1).trim();
            // "(Extended)", "(Director's Cut)"; years and what is said above are left out.
            if (x.length() > 3 && x.length() < 24 && !x.matches("[\\d\\s\\-./]+")
                    && !TECH.matcher(x).find() && !x.equals(x.toUpperCase(Locale.ROOT))) out.add(x);
        }
        StringBuilder sb = new StringBuilder();
        for (String x : out) sb.append(sb.length() == 0 ? "" : " · ").append(x);
        return sb.toString();
    }

    /** Button texts for versions of one film; the group's name tells those apart that say the same. */
    public static List<String> labels(List<String> names, List<String> groups) {
        List<String> out = new ArrayList<>(), base = new ArrayList<>();
        for (String n : names) base.add(label(n));
        for (int i = 0; i < base.size(); i++) {
            String x = base.get(i), g = groups.get(i) == null ? "" : groups.get(i).trim();
            if (x.isEmpty() || Collections.frequency(base, x) > 1) x = x.isEmpty() ? g : g.isEmpty() ? x : x + " · " + g;
            if (x.isEmpty()) x = "Version";
            String unique = x;
            for (int n = 2; out.contains(unique); n++) unique = x + " (" + n + ")";
            out.add(unique);
        }
        return out;
    }

    /** One row per film, in the given order. {@code seen} keeps the first of each key between pages. */
    public static List<Models.Movie> unique(List<Models.Movie> page, Map<String, List<Models.Movie>> seen) {
        List<Models.Movie> out = new ArrayList<>();
        for (Models.Movie m : page) {
            String k = key(m);
            List<Models.Movie> same = seen.get(k);
            if (same == null) { seen.put(k, same = new ArrayList<>()); out.add(m); }
            same.add(m);
        }
        return out;
    }

    /** All versions of {@code m} in {@code pool}. */
    public static List<Models.Movie> versions(List<Models.Movie> pool, Models.Movie m) {
        String k = key(m);
        List<Models.Movie> out = new ArrayList<>();
        for (Models.Movie x : pool) if (k.equals(key(x))) out.add(x);
        return out;
    }

    /* ---------------- films that belong together ---------------- */

    private static final Pattern NUMBER = Pattern.compile("(?i)\\s+(?:(?:part|del|chapter|kapitel|vol\\.?|volume|episode)\\s+)?(\\d{1,2}|[ivx]{1,4})$");
    private static final Pattern AND_THE = Pattern.compile("(?i)\\s+(?:(?:and|&)\\s+the|och)\\s+");
    private static final Pattern CUT = Pattern.compile(":|\\s[\\-\\u2013]\\s");
    private static final String ARTICLES = " the a an en ett den det de ";

    /** What the films in a series share: "Rocky II" -> "rocky", "Harry Potter and the…" -> "harry potter". */
    static String stem(String title) {
        String s = title;
        Matcher m = CUT.matcher(s);
        if (m.find() && !norm(s.substring(0, m.start())).isEmpty()) s = s.substring(0, m.start());
        m = NUMBER.matcher(s);
        // "Apollo 13", "District 9" and "Blade Runner 2049" are names; a series rarely passes ten.
        if (m.find() && number(m.group(1)) <= 10 && m.start() > 0) s = s.substring(0, m.start());
        m = AND_THE.matcher(s);
        if (m.find() && words(norm(s.substring(0, m.start()))) >= 2) s = s.substring(0, m.start());
        return norm(s);
    }

    private static int words(String norm) {
        int n = 0;
        for (String w : norm.split(" ")) if (!w.isEmpty() && !ARTICLES.contains(" " + w + " ")) n++;
        return n;
    }

    private static int number(String s) {
        if (Character.isDigit(s.charAt(0))) return Integer.parseInt(s);
        int sum = 0, last = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            char ch = Character.toLowerCase(s.charAt(i));
            int v = ch == 'i' ? 1 : ch == 'v' ? 5 : 10;
            sum += v < last ? -v : v;
            last = Math.max(last, v);
        }
        return sum;
    }

    /** What to search the catalogue for to find the versions and the series of a film. */
    public static String query(Models.Movie m) {
        // "Fast & Furious" is stored without "and".
        String stem = stem(title(m.name)), q = (" " + stem + " ").replace(" and ", " ").trim();
        return q.isEmpty() ? stem : q;
    }

    /**
     * The films in the same series as {@code m}, itself included, oldest first and one per film;
     * empty when there is no other. A single word ("Alien") only joins titles with the same stem
     * ("Alien: Covenant", "Alien 3"), two words or more also what starts with them.
     */
    public static List<Models.Movie> series(List<Models.Movie> pool, Models.Movie m) {
        final String stem = stem(title(m.name)), own = key(m);
        boolean loose = words(stem) >= 2;
        Map<String, Models.Movie> found = new LinkedHashMap<>();
        found.put(own, m);
        boolean dated = when(m) > 0;
        for (Models.Movie x : pool) {
            String t = title(x.name);
            if (!stem.equals(stem(t)) && !(loose && (norm(t) + " ").startsWith(stem + " "))) continue;
            String k = key(x);
            if (found.containsKey(k)) continue;
            found.put(k, x);
            dated &= when(x) > 0;
        }
        // The same title from another year is a remake, not a part.
        Set<String> titles = new LinkedHashSet<>();
        for (Models.Movie x : found.values()) titles.add(norm(title(x.name)));
        if (titles.size() < 2) return new ArrayList<>();
        List<Models.Movie> out = new ArrayList<>(found.values());
        final boolean byDate = dated;
        Collections.sort(out, new Comparator<Models.Movie>() {
            @Override public int compare(Models.Movie a, Models.Movie b) {
                int d = byDate ? Integer.compare(when(a), when(b)) : Integer.compare(part(a), part(b));
                return d != 0 ? d : norm(title(a.name)).compareTo(norm(title(b.name)));
            }
        });
        return out;
    }

    /** The number in the title, 1 for the film without one. */
    private static int part(Models.Movie m) {
        String s = title(m.name);
        Matcher cut = CUT.matcher(s);
        if (cut.find() && cut.start() > 0) s = s.substring(0, cut.start());
        Matcher n = NUMBER.matcher(s);
        return n.find() ? number(n.group(1)) : 1;
    }
}
