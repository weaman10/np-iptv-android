package com.npiptv.app.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Foreign XMLTV schedules (epgshare01), one file per country, streamed and cached on disk.
 * The Swedish source says which matches exist; these guides only add proof of where they air.
 */
public final class WorldGuide {
    private WorldGuide() {}

    private static final Map<String, String> FILES = new HashMap<>();
    static {
        FILES.put("se", "SE1");
        FILES.put("uk", "UK1");
        FILES.put("us", "US2");
        FILES.put("de", "DE1");
        FILES.put("fr", "FR1");
        FILES.put("es", "ES1");
        FILES.put("it", "IT1");
        FILES.put("nl", "NL1");
        FILES.put("pt", "PT1");
        FILES.put("no", "NO1");
        FILES.put("dk", "DK1");
        FILES.put("fi", "FI1");
        FILES.put("pl", "PL1");
        FILES.put("tr", "TR3");
        FILES.put("au", "AU1");
        FILES.put("br", "BR1");
        FILES.put("ar", "BEIN1");
        FILES.put("ca", "CA2");
    }

    /** "Liverpool v Everton", "Team A - Team B", "A vs. B", "A møder B"... */
    private static final Pattern FIXTURE = Pattern.compile(
            "\\S\\s+(?:-|–|vs\\.?|møder|mot|v|x|@)\\s+\\S");
    private static final Pattern SPORT_CHANNEL = Pattern.compile(
            "(?i)(?<![a-z])(?:sports?|espn|fs1|fs2|tnt|tsn|golf|tennis|nbc|usa|dazn|bein)(?![a-z])");
    private static final Pattern SPORT_CATEGORY = Pattern.compile(
            "(?i)sport|soccer|football|basketball|hockey|baseball|tennis|golf");
    private static final int MAX_PROGRAMS = 16000;   // Poland has 14 500, its football near the end

    /** Prioritised countries first, then the rest in MatchResolver.COUNTRY order. */
    private static final List<String> ORDER = new ArrayList<>();
    static {
        ORDER.add("se");
        ORDER.add("uk");
        ORDER.add("us");
        for (String code : MatchResolver.countryOrder()) {
            if (FILES.containsKey(code) && !ORDER.contains(code)) ORDER.add(code);
        }
        for (String code : FILES.keySet()) if (!ORDER.contains(code)) ORDER.add(code);
    }

    /** The viewer's own country is fetched before all others. */
    private static volatile String home = "se";
    public static void setHome(String country) { home = country; }

    public static boolean has(String country) { return FILES.containsKey(country); }

    private static final long KEEP_BACK_MS = 6L * 3600 * 1000;
    private static final long KEEP_AHEAD_MS = 84L * 3600 * 1000;
    private static final long DISK_TTL_MS = 36L * 3600 * 1000;
    private static final long FRESH_MS = 12L * 3600 * 1000;
    private static final long RETRY_MS = 10 * 60 * 1000L;

    private static final Map<String, List<SportsExtra.SweProgram>> memory = new HashMap<>();
    /** When the data in memory was fetched (a disk cache uses the file time). */
    private static final Map<String, Long> memoryAt = new HashMap<>();
    private static final Map<String, Long> failed = new HashMap<>();
    private static final Set<String> queue = new LinkedHashSet<>();
    private static Thread worker;
    /** Being fetched right now: asking for it again must not start it over. */
    private static String fetching;
    private static boolean diskRead;
    private static boolean gotNew;
    private static volatile int generation;
    private static volatile Runnable listener;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Every programme in memory (all countries); the disk cache is read on the first call. */
    public static List<SportsExtra.SweProgram> programs(Context c) {
        synchronized (WorldGuide.class) {
            readDisk(c);
            List<SportsExtra.SweProgram> out = new ArrayList<>();
            for (List<SportsExtra.SweProgram> list : memory.values()) out.addAll(list);
            return out;
        }
    }

    /** Steps when a country's data is replaced. */
    public static int generation() { return generation; }

    /** Runs on the main thread when the queue is empty and at least one country got new data. */
    public static void setListener(Runnable r) { listener = r; }

    /**
     * Fetches the countries that are missing or older than 12 h, one at a time on a single
     * low-priority thread. Never blocks the caller.
     */
    public static void ensure(Context c, Set<String> countries) {
        if (countries == null || countries.isEmpty()) return;
        Context app = c.getApplicationContext();
        synchronized (WorldGuide.class) {
            readDisk(app);
            long now = System.currentTimeMillis();
            for (String code : countries) {
                if (!FILES.containsKey(code) || code.equals(fetching)) continue;
                Long at = memoryAt.get(code);
                if (at != null && memory.containsKey(code) && now - at < FRESH_MS) continue;
                Long bad = failed.get(code);
                if (bad != null && now - bad < RETRY_MS) continue;
                queue.add(code);
            }
            if (queue.isEmpty()) return;
            if (worker == null || !worker.isAlive()) {
                worker = new Thread(worker(app), "world-guide");
                worker.setDaemon(true);
                worker.start();
            }
        }
    }

    private static int rank(String code) {
        if (code.equals(home)) return -1;
        int i = ORDER.indexOf(code);
        return i < 0 ? ORDER.size() : i;
    }

    private static int phase(String code) {
        return rank(code) < 3 ? 0 : 1;
    }

    /** Highest-priority country in the queue; null when empty. Caller holds the lock. */
    private static String nextCode() {
        String best = null;
        for (String code : queue) if (best == null || rank(code) < rank(best)) best = code;
        if (best != null) queue.remove(best);
        return best;
    }

    private static Runnable worker(final Context c) {
        return new Runnable() {
            @Override public void run() {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                int phase = -1;
                for (;;) {
                    String code;
                    boolean fire = false;
                    synchronized (WorldGuide.class) {
                        code = fetching = nextCode();
                        if (code == null) {
                            fire = gotNew;
                            gotNew = false;
                            worker = null;
                        } else {
                            int p = phase(code);
                            if (phase >= 0 && p != phase) {   // prioritised countries done
                                fire = gotNew;
                                gotNew = false;
                            }
                            phase = p;
                        }
                    }
                    if (code == null) {
                        Runnable r = listener;
                        if (fire && r != null) MAIN.post(r);
                        return;
                    }
                    Runnable r = listener;
                    if (fire && r != null) MAIN.post(r);
                    fetch(c, code);
                }
            }
        };
    }

    private static String url(String code) {
        return "https://epgshare01.online/epgshare01/epg_ripper_" + FILES.get(code) + ".xml.gz";
    }

    private static File cacheFile(Context c, String code) {
        return new File(c.getCacheDir(), "world_" + code + ".tsv");
    }

    /** Disk cache, once: world_&lt;country&gt;.tsv, one programme per line (start, end, country, channel, title, desc). */
    private static void readDisk(Context c) {
        if (diskRead) return;
        diskRead = true;
        long now = System.currentTimeMillis();
        for (String code : FILES.keySet()) {
            File f = cacheFile(c, code);
            if (!f.exists() || now - f.lastModified() > DISK_TTL_MS) continue;
            List<SportsExtra.SweProgram> list = readTsv(f, code);
            if (list == null) continue;
            memory.put(code, list);
            memoryAt.put(code, f.lastModified());
        }
    }

    private static List<SportsExtra.SweProgram> readTsv(File f, String code) {
        List<SportsExtra.SweProgram> out = new ArrayList<>();
        BufferedReader in = null;
        try {
            in = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            while ((line = in.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 6) continue;
                SportsExtra.SweProgram sp = new SportsExtra.SweProgram();
                try {
                    sp.start = Long.parseLong(p[0]);
                    sp.end = Long.parseLong(p[1]);
                } catch (NumberFormatException e) {
                    continue;
                }
                sp.country = p[2].isEmpty() ? code : p[2];
                sp.channel = p[3];
                sp.title = p[4];
                sp.desc = p[5];
                if (sp.start > 0 && sp.end > sp.start && !sp.channel.isEmpty()) out.add(sp);
            }
        } catch (Exception e) {
            return null;   // a half-read cache is not trusted; the country is fetched again
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
        }
        return out;
    }

    /** Streams one country to .tmp and swaps it in only when the whole file parsed. */
    private static void fetch(Context c, String code) {
        File f = cacheFile(c, code);
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        InputStream in = null;
        OutputStreamWriter out = null;
        List<SportsExtra.SweProgram> list = null;
        boolean done = false;
        try {
            Http.Conditional cond = Http.conditionalStream(url(code), null, null, 25000);
            if (cond.stream == null) throw new java.io.IOException("No stream");
            in = Http.maybeGunzip(cond.stream);
            XmlPullParser p = Xml.newPullParser();
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            p.setInput(in, null);   // detects the encoding and skips the BOM some files start with
            out = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            list = parse(p, code, out);
            out.close();
            out = null;
            if (!tmp.renameTo(f)) {
                copy(tmp, f);
                tmp.delete();
            }
            done = true;
            synchronized (WorldGuide.class) {
                memory.put(code, list);
                memoryAt.put(code, System.currentTimeMillis());
                generation++;
                gotNew = true;
            }
        } catch (Throwable e) {
            list = null;   // an error (even OutOfMemoryError) must never crash the app
            android.util.Log.w("WorldGuide", code + ": " + e);
            synchronized (WorldGuide.class) { failed.put(code, System.currentTimeMillis()); }
        } finally {
            list = null;
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            if (!done) tmp.delete();
        }
    }

    private static void copy(File from, File to) throws java.io.IOException {
        InputStream in = new FileInputStream(from);
        OutputStream out = new FileOutputStream(to);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            try { out.close(); } catch (Exception ignored) {}
        }
    }

    /** Keeps the programmes near now that look like a fixture, writing each to the cache. */
    private static List<SportsExtra.SweProgram> parse(XmlPullParser p, String code,
                                                      OutputStreamWriter out) throws Exception {
        List<SportsExtra.SweProgram> list = new ArrayList<>();
        Map<String, String> names = new HashMap<>();   // channel id -> first display name
        String curChannel = null, progChannel = null;
        long start = 0, end = 0;
        String title = "", sub = "", desc = "";
        boolean sportCat = false;
        long now = System.currentTimeMillis();
        long keepFrom = now - KEEP_BACK_MS, keepTo = now + KEEP_AHEAD_MS;
        int ev;
        while (list.size() < MAX_PROGRAMS && (ev = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                String n = p.getName();
                if ("channel".equals(n)) {
                    curChannel = p.getAttributeValue(null, "id");
                } else if ("display-name".equals(n)) {
                    String v = clean(p.nextText());
                    if (curChannel != null && !v.isEmpty() && !names.containsKey(curChannel)) {
                        names.put(curChannel, v);
                    }
                } else if ("programme".equals(n)) {
                    progChannel = p.getAttributeValue(null, "channel");
                    start = Util.parseXmltvTime(p.getAttributeValue(null, "start"));
                    end = Util.parseXmltvTime(p.getAttributeValue(null, "stop"));
                    title = ""; sub = ""; desc = ""; sportCat = false;
                    if (end <= start || end <= keepFrom || start >= keepTo) progChannel = null;   // skip its texts
                } else if (progChannel != null) {
                    if ("title".equals(n)) title = clean(p.nextText());
                    else if ("sub-title".equals(n)) sub = clean(p.nextText());
                    else if ("desc".equals(n)) desc = clean(p.nextText());
                    else if ("category".equals(n) && !sportCat
                            && SPORT_CATEGORY.matcher(clean(p.nextText())).find()) sportCat = true;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                String n = p.getName();
                if ("channel".equals(n)) {
                    curChannel = null;
                } else if ("programme".equals(n) && progChannel != null) {
                    String channel = names.get(progChannel);
                    if (channel != null && start > 0 && end > start && end > keepFrom && start < keepTo
                            && (FIXTURE.matcher(title + " " + sub + " " + desc).find()
                            || sportCat || SPORT_CHANNEL.matcher(channel).find())) {
                        SportsExtra.SweProgram sp = new SportsExtra.SweProgram();
                        sp.start = start;
                        sp.end = end;
                        sp.country = code;
                        sp.channel = channel;
                        sp.title = sub.isEmpty() ? title : title + " · " + sub;
                        sp.desc = desc.length() > 200 ? desc.substring(0, 200) : desc;
                        list.add(sp);
                        out.write(sp.start + "\t" + sp.end + "\t" + code + "\t" + channel + "\t"
                                + sp.title + "\t" + sp.desc + "\n");
                    }
                    progChannel = null;
                }
            }
        }
        return list;
    }

    /** One line per programme: no tabs or line breaks inside a field. */
    private static String clean(String s) {
        if (s == null) return "";
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }
}
