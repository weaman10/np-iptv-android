package com.npiptv.app.data;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A downloaded subtitle file (SRT or WebVTT), and what to search for to find one. */
public final class Subtitles {
    private static final Pattern TIME = Pattern.compile(
            "(?:(\\d+):)?(\\d{1,2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(?:(\\d+):)?(\\d{1,2}):(\\d{2})[,.](\\d{1,3})");

    private final List<long[]> times = new ArrayList<>();
    private final List<String> texts = new ArrayList<>();

    private Subtitles() {}

    /** Null when the file holds no lines to show. */
    public static Subtitles parse(byte[] file) {
        String s;
        try {
            s = Charset.forName("UTF-8").newDecoder().decode(ByteBuffer.wrap(file)).toString();
        } catch (CharacterCodingException e) {
            s = new String(file, Charset.forName("windows-1252"));
        }
        Subtitles out = new Subtitles();
        for (String block : s.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').split("\n\\s*\n")) {
            Matcher m = TIME.matcher(block);
            if (!m.find()) continue;
            int line = block.indexOf('\n', m.end());
            String text = line < 0 ? "" : block.substring(line + 1).replaceAll("<[^>]*>|\\{[^}]*\\}", "").trim();
            if (text.isEmpty()) continue;
            out.times.add(new long[]{ms(m, 1), ms(m, 5)});
            out.texts.add(text);
        }
        return out.texts.isEmpty() ? null : out;
    }

    private static long ms(Matcher m, int g) {
        long hours = m.group(g) == null ? 0 : Long.parseLong(m.group(g));
        String frac = (m.group(g + 3) + "00").substring(0, 3);
        return ((hours * 60 + Long.parseLong(m.group(g + 1))) * 60 + Long.parseLong(m.group(g + 2))) * 1000
                + Long.parseLong(frac);
    }

    /** The text to show at this position, "" between lines. */
    public String at(long ms) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < times.size(); i++) {
            long[] t = times.get(i);
            if (ms >= t[0] && ms < t[1]) sb.append(sb.length() == 0 ? "" : "\n").append(texts.get(i));
        }
        return sb.toString();
    }

    private static final Pattern PREFIX = Pattern.compile("^\\s*(?:[\\[(|]?[A-Z0-9]{2,6}[\\])|]?\\s*[|:\\-\\u2013]\\s+)+");
    private static final Pattern NOISE = Pattern.compile(
            "(?i)[(\\[{][^)\\]}]*[)\\]}]|\\b(4k|uhd|fhd|hd|sd|hevc|x26[45]|h\\.?26[45]|1080p|2160p|720p|multi|sub(bed)?)\\b");

    /** The plain title of a film or series: "SE | Heat (1995) 4K" -> "Heat". */
    public static String title(String name) {
        if (name == null) return "";
        String t = NOISE.matcher(PREFIX.matcher(name).replaceFirst("")).replaceAll(" ");
        t = t.replaceAll("\\s+", " ").replaceAll("[\\s\\-|:]+$", "").trim();
        return t.isEmpty() ? name.trim() : t;
    }
}
