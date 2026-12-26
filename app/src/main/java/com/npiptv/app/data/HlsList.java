package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Just enough of an HLS playlist to record a live channel and play the recording. */
final class HlsList {
    static final class Seg {
        long seq;
        double sec;
        String url = "";
        /** EXT-X-KEY / EXT-X-MAP that apply, "" = none. */
        String key = "", map = "";
        /** The picture does not continue from the segment before. */
        boolean gap;
        long bytes;
    }

    final List<Seg> segs = new ArrayList<>();
    double target = 6;
    boolean ended;
    /** When the last segment ended by the sender's clock (EXT-X-PROGRAM-DATE-TIME), 0 = not told. */
    long endsAt;
    /** Set when this was a master playlist: the address of the best stream. */
    String variant = "";

    private static final Pattern URI_ATTR = Pattern.compile("URI=\"([^\"]*)\"");
    private static final Pattern BANDWIDTH = Pattern.compile("[:,]BANDWIDTH=(\\d+)");

    static HlsList parse(String text, String base) throws IOException {
        if (!text.replace("\uFEFF", "").trim().startsWith("#EXTM3U")) throw new IOException(Lang.t("not a playlist"));
        HlsList out = new HlsList();
        long seq = 0, best = -1, band = -1;
        String key = "", map = "";
        double sec = 0;
        boolean gap = false;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                Matcher m = BANDWIDTH.matcher(line);
                band = m.find() ? Long.parseLong(m.group(1)) : 0;
            } else if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) seq = Long.parseLong(after(line));
            else if (line.startsWith("#EXT-X-TARGETDURATION:")) out.target = Double.parseDouble(after(line));
            else if (line.startsWith("#EXTINF:")) sec = Double.parseDouble(after(line).split(",")[0].trim());
            else if (line.startsWith("#EXT-X-PROGRAM-DATE-TIME:")) out.endsAt = date(after(line));
            else if (line.equals("#EXT-X-DISCONTINUITY")) gap = true;
            else if (line.equals("#EXT-X-ENDLIST")) out.ended = true;
            else if (line.startsWith("#EXT-X-BYTERANGE")) throw new IOException(Lang.t("split segments are not supported"));
            else if (line.startsWith("#EXT-X-KEY:")) key = line.contains("METHOD=NONE") ? "" : absolute(line, base);
            else if (line.startsWith("#EXT-X-MAP:")) map = absolute(line, base);
            else if (!line.isEmpty() && line.charAt(0) != '#') {
                if (band >= 0) {
                    if (band > best) { best = band; out.variant = resolve(base, line); }
                    band = -1;
                    continue;
                }
                Seg s = new Seg();
                s.seq = seq++;
                s.sec = sec;
                if (out.endsAt > 0) out.endsAt += (long) (sec * 1000);
                s.url = resolve(base, line);
                // Without an IV the number of the segment is the IV, and the recording has its own numbers.
                s.key = key.isEmpty() || key.contains("IV=") ? key
                        : key + String.format(Locale.ROOT, ",IV=0x%032X", s.seq);
                s.map = map;
                s.gap = gap;
                gap = false;
                out.segs.add(s);
            }
        }
        return out;
    }

    private static final Pattern DATE = Pattern.compile("(\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d)(\\.\\d+)?(?:Z|([+-])(\\d\\d):?(\\d\\d))");

    private static long date(String v) {
        Matcher m = DATE.matcher(v);
        if (!m.find()) return 0;
        long t = Util.utc(m.group(1).replace('T', ' '));
        if (t <= 0) return 0;
        if (m.group(2) != null) t += (long) (Double.parseDouble("0" + m.group(2)) * 1000);
        if (m.group(3) != null) {
            long off = (Integer.parseInt(m.group(4)) * 60 + Integer.parseInt(m.group(5))) * 60_000L;
            t += m.group(3).equals("+") ? -off : off;
        }
        return t;
    }

    /** What a viewer at least is behind, in words; "" when it cannot be told. A whole segment must exist before it is sent. */
    String behind(long now) {
        if (segs.isEmpty()) return "";
        double last = segs.get(segs.size() - 1).sec;
        long late = now - endsAt;
        boolean stamped = endsAt > 0 && late > -5000 && late < 600_000;
        return Lang.t("at least ") + Math.round(last + (stamped ? Math.max(0, late) / 1000.0 : 0)) + Lang.t(" s behind")
                + (stamped ? "" : Lang.t(" (cannot be measured)"));
    }

    private static String after(String line) { return line.substring(line.indexOf(':') + 1).trim(); }

    private static String absolute(String line, String base) {
        Matcher m = URI_ATTR.matcher(line);
        return m.find() ? line.substring(0, m.start(1)) + resolve(base, m.group(1)) + line.substring(m.end(1)) : line;
    }

    private static String resolve(String base, String ref) {
        try { return URI.create(base).resolve(ref).toString(); } catch (IllegalArgumentException e) { return ref; }
    }

    /** The recording as a live playlist. gapsBefore = breaks among the segments that are deleted. */
    static String write(List<Seg> segs, long gapsBefore) {
        double longest = 1;
        for (Seg s : segs) longest = Math.max(longest, s.sec);
        StringBuilder sb = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:")
                .append((long) Math.ceil(longest)).append("\n#EXT-X-MEDIA-SEQUENCE:")
                .append(segs.isEmpty() ? 0 : segs.get(0).seq)
                .append("\n#EXT-X-DISCONTINUITY-SEQUENCE:").append(gapsBefore).append('\n');
        String key = "", map = "";
        for (int i = 0; i < segs.size(); i++) {
            Seg s = segs.get(i);
            if (s.gap && i > 0) sb.append("#EXT-X-DISCONTINUITY\n");
            if (!s.key.equals(key)) sb.append(s.key.isEmpty() ? "#EXT-X-KEY:METHOD=NONE" : s.key).append('\n');
            if (!s.map.equals(map) && !s.map.isEmpty()) sb.append(s.map).append('\n');
            key = s.key;
            map = s.map;
            sb.append(String.format(Locale.ROOT, "#EXTINF:%.3f,\n", s.sec)).append(s.url).append('\n');
        }
        return sb.toString();
    }
}
