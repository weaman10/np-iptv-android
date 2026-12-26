package com.npiptv.app.data;

import com.npiptv.app.Lang;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Util {
    private static final Pattern EXT = Pattern.compile("\\.([A-Za-z0-9]{2,4})(?:\\?|$)");
    private static final Pattern NAME_LAND = Pattern.compile("^\\s*(US|UK|SE|NO|DK|FI|PL|DE|FR|ES|NL|PT|CA|AU|AR|BR|TR|MX):\\s*");
    private static final Pattern NAME_QUALITY = Pattern.compile("\\s*\\|\\s*(HD|FHD|UHD|4K|SD|VIP|HEVC)\\s*$");
    private static final Pattern B64 = Pattern.compile("^[A-Za-z0-9+/=\\s]+$");

    /** File type of a stream address ("mkv"), or "mp4" when it has none. */
    public static String extOf(String url) {
        Matcher m = EXT.matcher(url == null ? "" : url);
        return m.find() ? m.group(1) : "mp4";
    }

    /** What the stream itself says, never the channel name. transfer = media3's C.COLOR_TRANSFER_*. */
    public static String hdrLabel(String mime, int transfer) {
        if (mime != null && mime.contains("dolby-vision")) return "Dolby Vision";
        return transfer == 6 ? "HDR10" : transfer == 7 ? "HLG" : "";
    }

    /** "Dolby Digital+ 5.1", "Dolby Atmos", "AAC 5.1"; "" for ordinary stereo. */
    public static String audioLabel(String mime, int channels) {
        String codec = audioCodec(mime);
        if (codec.isEmpty() || codec.equals("Dolby Atmos")) return codec;
        String layout = channels == 6 ? " 5.1" : channels == 8 ? " 7.1" : channels == 2 ? " 2.0" : "";
        boolean cinema = codec.startsWith("Dolby") || codec.equals("TrueHD") || codec.equals("DTS");
        return cinema || channels > 2 ? codec + layout : "";
    }

    public static String audioCodec(String type) {
        String mime = type == null ? "" : type.toLowerCase(java.util.Locale.ROOT);
        if (mime.contains("eac3-joc")) return "Dolby Atmos";
        if (mime.contains("eac3") || mime.contains("ec-3")) return "Dolby Digital+";
        if (mime.contains("ac-3") || mime.contains("ac3")) return "Dolby Digital";
        if (mime.contains("ac4")) return "Dolby AC-4";
        if (mime.contains("true-hd") || mime.contains("truehd")) return "TrueHD";
        if (mime.contains("dts")) return "DTS";
        if (mime.contains("opus")) return "Opus";
        if (mime.contains("aac")) return "AAC";
        if (mime.contains("mp4a")) return "AAC";
        if (mime.contains("mpeg-l2")) return "MP2";
        if (mime.contains("mp3") || mime.contains("mpeg")) return "MP3";
        return "";
    }

    private Util() {}

    public static String normalizeServer(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return s;
        s = withScheme(s);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        s = s.replaceAll("/player_api\\.php.*$", "");
        s = s.replaceAll("/get\\.php.*$", "");
        s = s.replaceAll("/xmltv\\.php.*$", "");
        return s;
    }

    /** TV keyboards write "Http://"; many people leave the scheme out. */
    private static String withScheme(String s) {
        String low = s.toLowerCase(Locale.ROOT);
        if (low.startsWith("https://")) return "https://" + s.substring(8);
        if (low.startsWith("http://")) return "http://" + s.substring(7);
        return "http://" + s;
    }

    /** The comma before the name: the first one outside quotes (names may contain commas). */
    static int nameComma(String meta) {
        boolean quoted = false;
        for (int i = 0; i < meta.length(); i++) {
            char ch = meta.charAt(i);
            if (ch == '"') quoted = !quoted;
            else if (ch == ',' && !quoted) return i;
        }
        return meta.lastIndexOf(',');   // unbalanced quotes
    }

    /** A typed address with its scheme, or "" when it cannot be one ("http", "test"). */
    public static String webAddress(String typed) {
        String s = typed == null ? "" : typed.trim();
        if (s.isEmpty()) return "";
        s = withScheme(s);
        try {
            String host = new java.net.URL(s).getHost();
            return host.contains(".") || host.contains(":") || host.equals("localhost") ? s : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** "http://host:8080" from any stream URL (scheme + authority). */
    /** The TV warns about full storage at some hundred MB: this much is always left to it. */
    public static final long KEEP_FREE = 1024L * 1024 * 1024;

    /** How much video may lie on disk: the chosen size, less when the device is short of space. */
    public static long videoRoom(long chosen, long used, long free) {
        return Math.max(0, Math.min(chosen, used + free - KEEP_FREE));
    }

    public static String hostOf(String url) {
        if (url == null) return "";
        int scheme = url.indexOf("://");
        if (scheme < 0) return "";
        int slash = url.indexOf('/', scheme + 3);
        return slash < 0 ? url : url.substring(0, slash);
    }

    /** Same path and query, but served by another host ("only this channel" fallback). */
    public static String swapHost(String url, String newBase) {
        if (url == null || url.isEmpty()) return url;
        String base = normalizeServer(newBase);
        if (base.isEmpty()) return url;
        int scheme = url.indexOf("://");
        if (scheme < 0) return url;
        int slash = url.indexOf('/', scheme + 3);
        String pathAndQuery = slash < 0 ? "/" : url.substring(slash);
        return base + pathAndQuery;
    }

    public static String joinUrl(String base, String path) {
        if (base == null) base = "";
        if (base.endsWith("/") && path.startsWith("/")) return base + path.substring(1);
        if (!base.endsWith("/") && !path.startsWith("/")) return base + "/" + path;
        return base + path;
    }

    /** Title of a film or episode. Channels keep their name as it came: {@link Tidy} needs the country. */
    public static String cleanName(String name) {
        if (name == null) return "";
        // "IT: Chapter Two" is a title, "SE: Bron" is not.
        String s = name.indexOf(':') < 0 ? name : NAME_LAND.matcher(name).replaceAll("");
        if (s.indexOf('|') >= 0) s = NAME_QUALITY.matcher(s).replaceAll("");
        return s.trim();
    }

    public static String b64(String v) {
        if (v == null) return "";
        String s = v.trim();
        if (s.isEmpty() || s.length() % 4 != 0) return v;
        if (!B64.matcher(s).matches()) return v;
        try {
            byte[] raw = Base64.decode(s, Base64.DEFAULT);
            String out = new String(raw, StandardCharsets.UTF_8);
            int printable = 0;
            for (int i = 0; i < out.length(); i++) {
                char c = out.charAt(i);
                if (c == '\n' || c == '\r' || c == '\t' || (c >= 32 && c < 127) || c > 159) printable++;
            }
            if (out.length() > 0 && printable >= out.length() * 0.9 && !out.contains("\uFFFD")) return out;
        } catch (Exception ignored) {}
        return v;
    }

    public static String initials(String name) {
        if (name == null) return "?";
        String s = name.trim();
        if (s.isEmpty()) return "?";
        String[] p = s.split("\\s+");
        if (p.length == 1) return p[0].substring(0, Math.min(2, p[0].length())).toUpperCase(Locale.ROOT);
        return (p[0].charAt(0) + "" + p[1].charAt(0)).toUpperCase(Locale.ROOT);
    }

    /** SimpleDateFormat is not thread-safe and costly to build: one per thread. */
    private static final ThreadLocal<SimpleDateFormat> HM = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("HH:mm", Lang.locale());
        }
    };
    private static final ThreadLocal<SimpleDateFormat> DATE_SHORT =
            new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("EEE d MMM", Lang.locale());
        }
    };
    private static final ThreadLocal<Date> SCRATCH_DATE = new ThreadLocal<Date>() {
        @Override protected Date initialValue() { return new Date(); }
    };

    /** Follows a time-zone change made while the app runs (the format caches the zone). */
    private static SimpleDateFormat withZone(SimpleDateFormat f) {
        java.util.TimeZone now = java.util.TimeZone.getDefault();
        if (!now.equals(f.getTimeZone())) f.setTimeZone(now);
        return f;
    }

    public static String hm(long ts) {
        Date d = SCRATCH_DATE.get();
        d.setTime(ts);
        return withZone(HM.get()).format(d);
    }

    public static String dateShort(long ts) {
        Date d = SCRATCH_DATE.get();
        d.setTime(ts);
        return withZone(DATE_SHORT.get()).format(d);
    }

    public static String clock() {
        return hm(System.currentTimeMillis());
    }

    private static final Pattern XMLTV_TIME =
            Pattern.compile("^(\\d{14})\\s*([+-](\\d{2})(\\d{2}))?.*$");

    /** "20261223180000 +0100" without a date formatter (guides hold 100 000+ times); 0 = other form. */
    private static long fastXmltvTime(String s) {
        if (s.length() != 20 || s.charAt(14) != ' ' || s.charAt(15) != '+' && s.charAt(15) != '-') return 0;
        for (int i = 0; i < 20; i++) {
            if (i != 14 && i != 15 && (s.charAt(i) < '0' || s.charAt(i) > '9')) return 0;
        }
        int y = digits(s, 0, 4), mo = digits(s, 4, 6), d = digits(s, 6, 8);
        if (mo < 1 || mo > 12) return 0;
        int yy = mo <= 2 ? y - 1 : y, mm = mo <= 2 ? mo + 9 : mo - 3;   // the year starts in March
        long days = 365L * yy + yy / 4 - yy / 100 + yy / 400 + (153 * mm + 2) / 5 + d - 1 - 719468;
        long sec = days * 86400 + digits(s, 8, 10) * 3600 + digits(s, 10, 12) * 60 + digits(s, 12, 14);
        long off = digits(s, 16, 18) * 3600 + digits(s, 18, 20) * 60;
        return (s.charAt(15) == '-' ? sec + off : sec - off) * 1000;
    }

    private static int digits(String s, int from, int to) {
        int n = 0;
        for (int i = from; i < to; i++) n = n * 10 + s.charAt(i) - '0';
        return n;
    }

    public static long parseXmltvTime(String raw) {
        if (raw == null) return 0;
        long fast = fastXmltvTime(raw);
        if (fast > 0) return fast;
        Matcher m = XMLTV_TIME.matcher(raw.trim());
        if (!m.matches()) return 0;
        String base = m.group(1);
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            long t = f.parse(base).getTime();
            if (m.group(2) != null) {
                int sign = m.group(2).startsWith("-") ? -1 : 1;
                int hh = Integer.parseInt(m.group(3));
                int mm = Integer.parseInt(m.group(4));
                t -= sign * (hh * 3600000L + mm * 60000L);
            }
            return t;
        } catch (Exception e) { return 0; }
    }

    public static String fmtDuration(long ms) {
        long total = ms / 1000;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        StringBuilder sb = new StringBuilder(8);
        if (h > 0) {
            sb.append(h).append(':');
            if (m < 10) sb.append('0');
        }
        sb.append(m).append(':');
        if (s < 10) sb.append('0');
        sb.append(s);
        return sb.toString();
    }

    /** Pure function of its input, so a bounded cache cannot change results (LruCache is thread-safe). */
    private static final android.util.LruCache<String, String> NORM_CACHE =
            new android.util.LruCache<>(4096);

    /** Only short strings (channel/team names) are cached; texts like title+desc are not. */
    static final int NORM_CACHE_MAX_LEN = 64;

    public static String norm(String s) {
        if (s == null || s.isEmpty()) return "";
        boolean cacheable = s.length() <= NORM_CACHE_MAX_LEN;
        if (cacheable) {
            String hit = NORM_CACHE.get(s);
            if (hit != null) return hit;
        }
        String n = normUncached(s);
        if (cacheable) NORM_CACHE.put(s, n);
        return n;
    }

    /**
     * Same result as {@link #norm} without touching NORM_CACHE (bulk scans must not flush it).
     * Lower case, no diacritics, every run of other characters becomes one space. Compatibility
     * forms are folded ("ᴿᴬᵂ" -> raw) and letters outside a-z (Cyrillic, Arabic…) are kept.
     */
    public static String normUncached(String s) {
        if (s == null || s.isEmpty()) return "";
        String n = s;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) {
                n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD);
                break;
            }
        }
        StringBuilder sb = new StringBuilder(n.length() + 4);
        boolean gap = false;
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (ch >= 'A' && ch <= 'Z') ch += 32;
            boolean keep = (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9');
            String fold = null;
            if (!keep && ch > 127) {
                if (Character.getType(ch) == Character.NON_SPACING_MARK) continue;
                fold = fold(ch);
                if (fold == null && Character.isLetterOrDigit(ch)) {
                    ch = Character.toLowerCase(ch);
                    keep = true;
                }
            }
            if (!keep && fold == null) { gap = true; continue; }
            if (gap && sb.length() > 0) sb.append(' ');
            gap = false;
            if (fold != null) sb.append(fold); else sb.append(ch);
        }
        return sb.toString();
    }

    /** Letters NFKD does not decompose. */
    private static String fold(char ch) {
        switch (ch) {
            case '\u00f8': case '\u00d8': return "o";
            case '\u00e6': case '\u00c6': return "ae";
            case '\u0153': case '\u0152': return "oe";
            case '\u00df': return "ss";
            case '\u0111': case '\u0110': case '\u00f0': case '\u00d0': return "d";
            case '\u0142': case '\u0141': return "l";
            case '\u0131': return "i";
            default: return null;
        }
    }

    /** Every word of an already normalised query occurs somewhere in the normalised name. */
    public static boolean hasWords(String name, String query) {
        if (query.isEmpty()) return false;
        for (String w : query.split(" ")) if (!name.contains(w)) return false;
        return true;
    }

    /**
     * Category filter: empty = show everything, otherwise every whitespace/comma
     * separated token must match a whole word in the category name.
     * "US, SE, UK" matches "|US| Sports", "SE: TV4" and "UK Entertainment".
     */
    private static String cachedFilter;
    private static String[] cachedTokens;

    private static synchronized String[] filterTokens(String filter) {
        if (!filter.equals(cachedFilter)) {
            cachedFilter = filter;
            cachedTokens = filter.split("[,;\\s]+");
        }
        return cachedTokens;
    }

    public static boolean matchesCategoryFilter(String name, String filter) {
        if (filter == null || filter.trim().isEmpty()) return true;
        String n = norm(name);
        if (n.isEmpty()) return false;
        String[] tokens = filterTokens(filter);
        for (String token : tokens) {
            String t = norm(token);
            if (t.isEmpty()) continue;
            if (n.equals(t)) return true;
            if (n.startsWith(t + " ") || n.endsWith(" " + t) || n.contains(" " + t + " ")) return true;
        }
        return false;
    }

    /** Heuristic for adult category names, used by parental controls. */
    /** What the viewer can do something about, instead of Java's English message. */
    public static String netError(Throwable e) {
        String m = e == null || e.getMessage() == null ? "" : e.getMessage();
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException
                || e instanceof java.net.NoRouteToHostException) return Lang.t("The server could not be reached. Check your internet connection and the address.");
        if (e instanceof java.net.SocketTimeoutException) return Lang.t("The server did not answer in time. Try again.");
        if (e instanceof javax.net.ssl.SSLException) return Lang.t("The secure connection failed.");
        java.util.regex.Matcher code = java.util.regex.Pattern.compile("HTTP\\D{0,3}(\\d{3})").matcher(m);
        if (code.find()) {
            String n = code.group(1);
            if (n.equals("407")) return Lang.t("The proxy refuses (407). Check the proxy username and password.");
            return n.equals("401") || n.equals("403") ? Lang.t("The server refuses (") + n + Lang.t("). Check your login details.")
                    : Lang.t("The server answered with error ") + n + ".";
        }
        return m.isEmpty() || e instanceof RuntimeException ? Lang.t("Something went wrong. Try again.") : m;
    }

    private static final java.util.regex.Pattern ADULT_AGE =
            java.util.regex.Pattern.compile("(?<!\\d)18\\s*\\+|\\+\\s*18(?!\\d)");

    public static boolean isAdult(String name) {
        String n = norm(name);
        return n.contains("adult") || n.contains("xxx") || n.contains("porn")
                || n.contains("vuxen") || n.contains("vuxna") || n.contains("erotik") || n.contains("erotic")
                || n.contains("18 plus") || name != null && ADULT_AGE.matcher(name).find();
    }

    public static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    static long utc(String time) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return f.parse(time).getTime();
        } catch (Exception e) { return -1; }
    }

    /** Null when the two times cannot be compared. Rounded, the clocks are read a moment apart. */
    static Long serverOffset(String localTime, long unixSec) {
        long local = utc(localTime);
        if (local < 0 || unixSec <= 0) return null;
        long quarter = 15 * 60_000L;
        long off = Math.round((local - unixSec * 1000) / (double) quarter) * quarter;
        return Math.abs(off) <= 14 * 3600_000L ? off : null;
    }

    static String archiveStamp(long start, long offset) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(start + offset));
    }
}
