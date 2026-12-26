package com.npiptv.app.data;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cleans a messy channel list: names without "|SE|", "VIP" and "RAW", one row per channel and group,
 * and logo and guide id borrowed from the same channel elsewhere in the country.
 * Same rules as Tizen's js/tidy.js: fix both.
 */
public final class Tidy {
    private Tidy() {}

    public static final int SHOWN = 0, DUPLICATE = 1, DEAD = 2, HEADING = 3;

    static final class Row {
        long id;
        String sid = "", name = "", group = "", logo = "", epg = "";
        boolean archive;
        String clean = "";
        int hide;
    }

    private static final String CC = "(?:SE|SWE|NO|NOR|DK|DEN|DNK|FI|FIN|IS|UK|GB|US|USA|CA|CAN|DE|GER|NL|FR|FRA|ES|ESP|IT|ITA"
            + "|PL|POL|TR|TUR|PT|POR|AR|ARA|AU|BR|GR|MX|IN|IE|BE|CH|AT|RO|BG|HU|CZ|SK|RS|HR|BA|AL|RU|UA|IL|NORDIC)";
    private static final Pattern PREFIX = Pattern.compile("^[\\s\\[(|:]*(" + CC + ")(?:\\s*[\\])|:]+|\\s*[\\-\u2013]\\s)\\s*(?=\\S)");
    private static final Pattern SUFFIX = Pattern.compile("(?<=\\S)\\s*[\\[(|]\\s*(" + CC + ")\\s*[\\])|]?\\s*$");
    private static final Pattern[] TAGS = {PREFIX, SUFFIX};
    private static final Pattern JUNK = Pattern.compile("(?<![\\p{L}\\p{N}])(?:VIP|RAW|HEVC|[HX]\\.?26[45]|AVC|BACKUP|\\d{2,3} ?(?:FPS|fps))(?![\\p{L}\\p{N}])");
    private static final Pattern EMPTY = Pattern.compile("\\[\\s*\\]|\\(\\s*\\)");
    private static final Pattern BARS = Pattern.compile("[\u2502\u2503\u2551\u258e\u258c\u2758\u00a6]");
    private static final Pattern HEAD = Pattern.compile("^[#=*~_\u2500\u2501\u25ac\u25cf\u25a0\u2605\\-]{2,}.*[#=*~_\u2500\u2501\u25ac\u25cf\u25a0\u2605\\-]{2,}$");
    private static final Pattern MARKS = Pattern.compile("[\\u2122\\u00ae\\u2120]");
    private static final Pattern SYMBOLS = Pattern.compile("[\\p{So}\\p{Co}\\uFE0F]");
    private static final Pattern DOUBLE_BAR = Pattern.compile("\\|(?: ?\\|)+");
    private static final Set<String> QUALITY = new HashSet<>(Arrays.asList("hd", "fhd", "sd", "hq", "lq", "hevc", "avc",
            "h264", "h265", "x264", "x265", "raw", "vip", "hdr", "hdr10", "backup"));
    private static final Pattern NOT_ASCII_WORD = Pattern.compile("[^a-z0-9]+");
    private static final Pattern RATE = Pattern.compile("\\d{2}fps|\\d{3,4}p");
    private static final String[] JUNK_HINTS = {"VIP", "RAW", "HEVC", "26", "AVC", "BACKUP", "FPS", "fps"};

    /**
     * One matcher per pattern and thread. On Android each new one costs native memory and wakes the
     * garbage collector: a list of 40 000 channels took minutes. The plain checks before a pattern
     * are there for the same reason; they never change the result.
     */
    private static final ThreadLocal<Map<Pattern, Matcher>> MATCHERS = new ThreadLocal<Map<Pattern, Matcher>>() {
        @Override protected Map<Pattern, Matcher> initialValue() { return new HashMap<>(); }
    };

    private static Matcher on(Pattern p, String s) {
        Map<Pattern, Matcher> all = MATCHERS.get();
        Matcher m = all.get(p);
        if (m == null) all.put(p, m = p.matcher(s)); else m.reset(s);
        return m;
    }

    private static boolean hasAny(String s, String chars) {
        for (int i = 0; i < s.length(); i++) if (chars.indexOf(s.charAt(i)) >= 0) return true;
        return false;
    }

    private static boolean ascii(String s) {
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) return false;
        return true;
    }

    private static boolean space(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }

    private static boolean edge(char c) { return space(c) || "|:,_\u2013-".indexOf(c) >= 0; }

    /** Without separators at the ends, and with single spaces. */
    private static String trimEdges(String s) {
        int from = 0, to = s.length();
        while (from < to && edge(s.charAt(from))) from++;
        while (to > from && edge(s.charAt(to - 1))) to--;
        StringBuilder sb = new StringBuilder(to - from);
        boolean gap = false;
        for (int i = from; i < to; i++) {
            char c = s.charAt(i);
            if (space(c)) { gap = true; continue; }
            if (gap) sb.append(' ');
            gap = false;
            sb.append(c);
        }
        return sb.toString();
    }

    /** The name without country tag and stream words; unchanged when nothing would be left of it. */
    public static String clean(String name) { return clean(name, new String[1]); }

    /** Country in the name itself ("DE: Sky Sport"), or null. Written to land[0]. */
    private static String clean(String name, String[] land) {
        if (name == null) return "";
        String s = name;
        if (!ascii(s)) {
            s = on(MARKS, on(BARS, s).replaceAll("|")).replaceAll("");
            s = on(SYMBOLS, Normalizer.normalize(s, Normalizer.Form.NFKC)).replaceAll(" ");
        }
        boolean wrestling = s.contains("WWE");   // "WWE RAW" is a programme
        for (String before = null; !s.equals(before); ) {
            before = s;
            if (!wrestling) {
                for (String hint : JUNK_HINTS) {
                    if (s.contains(hint)) { s = on(JUNK, s).replaceAll(" "); break; }
                }
            }
            if (hasAny(s, "[(")) s = on(EMPTY, s).replaceAll(" ");
            for (Pattern p : TAGS) {
                if (!hasAny(s, p == PREFIX ? "])|:-\u2013" : "[(|")) continue;
                Matcher m = on(p, s);
                if (!m.find()) continue;
                if (land[0] == null) land[0] = m.group(1);
                s = m.replaceFirst("");
            }
            s = trimEdges(s);
            if (s.contains("||") || s.contains("| |")) s = on(DOUBLE_BAR, s).replaceAll("|");
        }
        return key(s).isEmpty() ? name.trim() : s;
    }

    /** The channel without its quality; 4K stays a channel of its own, and "ITV +1" is not "ITV 1". */
    static String key(String clean) {
        String t = clean.replace("+", " plus ").toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0, start = -1; i <= t.length(); ) {
            int c = i < t.length() ? t.codePointAt(i) : ' ';
            if (wordChar(c)) {
                if (start < 0) start = i;
            } else if (start >= 0) {
                String w = t.substring(start, i);
                start = -1;
                if (!quality(w)) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(w);
                }
            }
            i += Character.charCount(c);
        }
        return sb.toString();
    }

    private static boolean wordChar(int c) {
        if (Character.isLetterOrDigit(c)) return true;
        int type = Character.getType(c);
        return type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER;
    }

    private static boolean quality(String w) {
        if (QUALITY.contains(w)) return true;
        char last = w.charAt(w.length() - 1);
        return (last == 'p' || last == 's') && w.length() >= 4 && w.length() <= 5 && on(RATE, w).matches();
    }

    private static int rank(Row r) {
        String n = " " + on(NOT_ASCII_WORD, r.name.toLowerCase(Locale.ROOT)).replaceAll(" ") + " ";
        int q = n.contains(" fhd ") || n.contains(" 1080p ") ? 3 : n.contains(" hd ") || n.contains(" 720p ") ? 2
                : n.contains(" sd ") || n.contains(" lq ") || n.contains(" low ") ? 0 : 1;
        return q * 2 + (r.archive ? 1 : 0);
    }

    private static boolean heading(String name) {
        return !name.isEmpty() && !Character.isLetterOrDigit(name.charAt(0)) && on(HEAD, name).matches();
    }

    /** Fills clean, hide, logo and epg. lands: group id -> country. icons: guide id or name key -> logo. */
    static void run(List<Row> rows, Map<String, String> lands, Collection<String> dead, Map<String, String> icons) {
        Map<String, Row> best = new HashMap<>();
        Map<String, String> logos = new HashMap<>(), guides = new HashMap<>();
        List<String> keys = new ArrayList<>(rows.size());
        List<String> countries = new ArrayList<>(rows.size());
        Map<String, String> tags = new HashMap<>();
        for (Row r : rows) {
            String[] tag = new String[1];
            r.clean = clean(r.name, tag);
            String key = key(r.clean), land = lands.get(r.group);
            if (tag[0] != null) {
                land = tags.get(tag[0]);
                if (land == null) {
                    String code = VodFilter.region(tag[0]);
                    land = VodFilter.OTHER.equals(code) ? tag[0].toLowerCase(Locale.ROOT) : code;
                    tags.put(tag[0], land);
                }
            }
            keys.add(key);
            countries.add(land);
            r.hide = heading(r.name.trim()) ? HEADING : dead.contains(r.sid) ? DEAD : SHOWN;
            if (key.isEmpty()) continue;
            String wide = land + "|" + key;
            if (land != null && !r.logo.isEmpty() && !logos.containsKey(wide)) logos.put(wide, r.logo);
            if (land != null && !r.epg.isEmpty() && !guides.containsKey(wide)) guides.put(wide, r.epg);
            if (r.hide != SHOWN) continue;
            // Only within the group and country: "UK: Sky Sports 1" and "DE: Sky Sports 1" differ.
            Row old = best.get(r.group + "|" + wide);
            if (old == null || rank(r) > rank(old)) {
                if (old != null) old.hide = DUPLICATE;
                best.put(r.group + "|" + wide, r);
            } else r.hide = DUPLICATE;
        }
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            String key = keys.get(i), wide = countries.get(i) + "|" + key;
            if (key.isEmpty()) continue;
            if (r.epg.isEmpty() && guides.containsKey(wide)) r.epg = guides.get(wide);
            if (r.logo.isEmpty()) {
                String logo = logos.get(wide);
                if (logo == null && !r.epg.isEmpty()) logo = icons.get(r.epg);
                if (logo == null) logo = icons.get(key);
                if (logo != null) r.logo = logo;
            }
        }
    }
}
