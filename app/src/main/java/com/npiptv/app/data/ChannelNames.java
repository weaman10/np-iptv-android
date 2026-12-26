package com.npiptv.app.data;

import java.util.ArrayList;
import java.util.List;

/**
 * Normalises broadcaster/IPTV channel names for matching.
 * Removes quality/stream suffixes such as RAW, VIP, HEVC, 50fps, FHD, 4K
 * and applies a small set of common broadcaster aliases.
 */
public final class ChannelNames {
    private ChannelNames() {}

    private static final String[] REGION_TOKENS = {
            "se", "swe", "sverige", "sweden", "nordic", "norden",
            "scandinavia", "skandinavien"
    };

    private static final String[] DROP_TOKENS = {
            "raw", "vip", "hevc", "h265", "h264", "x265", "x264", "avc", "uhd", "fhd", "hd", "sd",
            "qhd", "hq", "lq", "4k", "8k", "50fps", "60fps", "25fps", "30fps", "fps", "hdr", "hdr10",
            "backup", "backupp", "low", "dolby", "atmos", "original", "multi", "sub", "subs"
    };

    /** Pure function of the name; bounded and thread-safe (android.util.LruCache). */
    private static final android.util.LruCache<String, String> NORMALIZE_CACHE =
            new android.util.LruCache<>(4096);
    private static final android.util.LruCache<String, String> BROADCAST_CACHE =
            new android.util.LruCache<>(2048);
    private static final java.util.regex.Pattern SPACE_BEFORE_DIGIT =
            java.util.regex.Pattern.compile(" (?=\\d)");

    public static String normalize(String name) {
        if (name == null || name.isEmpty()) return "";
        if (name.length() > Util.NORM_CACHE_MAX_LEN) return normalizeUncached(name);
        String hit = NORMALIZE_CACHE.get(name);
        if (hit != null) return hit;
        String out = normalizeUncached(name);
        NORMALIZE_CACHE.put(name, out);
        return out;
    }

    private static String normalizeUncached(String name) {
        String n = Util.norm(name);
        if (n.isEmpty()) return "";
        String[] parts = n.split(" ");
        List<String> keep = new ArrayList<>();
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i], next = i + 1 < parts.length ? parts[i + 1] : "";
            if (p.isEmpty() || drop(p)) continue;
            // "50 fps", "H.265"
            if (next.equals("fps") && digits(p, p.length())) continue;
            if (p.equals("h") && (next.equals("264") || next.equals("265"))) { i++; continue; }
            // "V Sport Ultra HD" is a channel of its own; elsewhere "ultra" is only a quality.
            if (p.equals("ultra") && !(n.startsWith("v ") || n.contains(" v "))) continue;
            keep.add(p);
        }
        String base = stripRegions(join(keep));
        return alias(base);
    }

    /** Playlists often prefix/suffix the country: "|SE| V Sport Premium", "V Sport Premium SE". */
    private static String stripRegions(String n) {
        if (n.isEmpty()) return n;
        String[] parts = n.split(" ");
        int start = 0, end = parts.length;
        while (start < end && isRegion(parts[start])) start++;
        while (end > start && isRegion(parts[end - 1])) end--;
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < end; i++) {
            if (parts[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    private static boolean isRegion(String p) {
        for (String r : REGION_TOKENS) if (p.equals(r)) return true;
        return false;
    }

    private static boolean drop(String p) {
        for (String d : DROP_TOKENS) if (p.equals(d)) return true;
        // e.g. "1080p", "2160p", "720p"
        int n = p.length() - 1;
        return (n == 3 || n == 4) && p.charAt(n) == 'p' && digits(p, n);
    }

    /** Plain loops: a pattern per word made the garbage collector work all through a guide load. */
    private static boolean digits(String s, int len) {
        for (int i = 0; i < len; i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return len > 0;
    }

    /** Services that only stream: their name says nothing about which IPTV channel shows the match. */
    public static boolean isStreaming(String broadcaster) {
        String n = " " + Util.norm(broadcaster) + " ";
        for (String s : STREAMING) if (n.contains(s)) return true;
        return false;
    }

    private static final String[] STREAMING = {
            " play ", " viaplay ", " dbet ", " bet365 ", " unibet ", " allente ", " expressen ",
            " youtube ", " disney ", " prime video ", " amazon ", " league pass ", " dazn ", " max ",
            " discovery ", " paramount ", " peacock ", " apple tv ", " netflix ", " espn select ",
            " facebook ", " fifa ", " aftonbladet ", " sportbladet "
    };

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(p);
        }
        return sb.toString();
    }

    /** Strict key for broadcaster comparison: same input on both sides. */
    public static String broadcastKey(String name) {
        if (name == null || name.isEmpty()) return "";
        boolean cacheable = name.length() <= Util.NORM_CACHE_MAX_LEN;
        if (cacheable) {
            String hit = BROADCAST_CACHE.get(name);
            if (hit != null) return hit;
        }
        String n = normalize(name);
        // "tv 4" and "v sport 1" are written inconsistently in playlists.
        String out = n.isEmpty() ? "" : SPACE_BEFORE_DIGIT.matcher(n).replaceAll("");
        if (cacheable) BROADCAST_CACHE.put(name, out);
        return out;
    }

    /** Common aliases between streaming names and Nordic TV channel names. */
    private static String alias(String n) {
        if (n.isEmpty()) return n;
        // Viasat Sport is the old name of V Sport; map every variant.
        if (n.startsWith("viasat ")) {
            String rest = n.substring(7).trim();
            if (rest.equals("sport")) return "v sport 1";
            if (rest.equals("fotboll") || rest.equals("fotball")
                    || rest.equals("football")) return "v sport football";
            if (rest.equals("sport fotboll")) return "v sport football";
            if (rest.startsWith("sport ")) return "v " + rest;
            return "v sport " + rest;
        }
        // Streaming services ("SVT Play", "Viaplay") are deliberately not mapped to a linear
        // channel: what they stream is usually not what the channel shows.
        if (n.startsWith("c more ")) {
            String rest = n.substring(7).trim();
            if (rest.startsWith("live")) return ("tv4 sport " + rest).trim();
            if (rest.equals("fotboll") || rest.equals("football")) return "tv4 fotboll";
            if (rest.equals("hockey")) return "tv4 hockey";
        }
        if (n.equals("tv4 football") || n.equals("tv4 fotball")) return "tv4 fotboll";
        if (n.equals("tv4 sportkanalen") || n.equals("sportkanalen")) return "tv4 sport";
        if (n.equals("v sport fotboll") || n.equals("v sport fotball")) return "v sport football";
        if (n.equals("v ultra") || n.equals("v sport uhd")) return "v sport ultra";
        if (n.equals("v sport")) return "v sport 1";
        if (n.equals("v sport winter")) return "v sport vinter";
        if (n.equals("nfl net")) return "nfl network";
        return n;
    }
}
