package com.npiptv.app.data;

import android.content.Context;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** XMLTV guide, cached to disk. */
public final class Epg {
    private static Epg instance;

    private final Context ctx;
    private volatile Map<String, List<Models.Program>> byId = new HashMap<>();
    private volatile Map<String, List<Models.Program>> byName = new HashMap<>();
    private final Map<String, List<Models.Program>> resolved = new HashMap<>();

    private String url = "";
    private volatile boolean loaded;
    private volatile boolean loading;
    private volatile String error;
    private volatile long lastAttempt;
    private static final long RETRY_AFTER_ERROR = 60_000L;

    private Epg(Context c) { ctx = c.getApplicationContext(); }

    public static synchronized Epg get(Context c) {
        if (instance == null) instance = new Epg(c);
        return instance;
    }

    /** Also fetches a newer guide when this one is old; the old one is used until then. */
    public boolean isLoaded() {
        if (loaded && !loading && old()) load(null);
        return loaded;
    }

    private volatile long loadedAt;

    private boolean old() { return System.currentTimeMillis() - loadedAt > 6 * 3600000L; }


    private volatile int generation;
    /** Steps whenever the programme data is replaced or cleared (cache key for derived data). */
    public int generation() { return generation; }
    public String error() { return error; }
    public String url() { return url; }

    public synchronized void reset(String newUrl) {
        if (newUrl != null && !newUrl.equals(url)) {
            icons = new HashMap<>();
            byId = new HashMap<>();
            byName = new HashMap<>();
            generation++;
            synchronized (resolved) { resolved.clear(); }
            loaded = false; error = null;
        }
        url = newUrl == null ? "" : newUrl;
    }

    public interface Callback { void done(int channels, String error); }

    private final List<Callback> waiting = new ArrayList<>();

    /** The callback always runs, on any thread; callers during a load wait for that load. */
    public void load(final Callback cb) {
        final String loadUrl;
        synchronized (this) {
            if (loading) {
                if (cb != null) waiting.add(cb);
                return;
            }
            boolean idle = loaded && !old() || url == null || url.isEmpty()
                    || error != null && System.currentTimeMillis() - lastAttempt < RETRY_AFTER_ERROR;
            loadUrl = idle ? null : url;
            if (!idle) {
                if (cb != null) waiting.add(cb);
                loading = true;
                lastAttempt = System.currentTimeMillis();
            }
        }
        if (loadUrl == null) {
            if (cb != null) cb.done(byId.size(), error);
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                String err = null;
                try {
                    File f = cacheFile(loadUrl);
                    boolean fresh = error == null && f.exists()
                            && System.currentTimeMillis() - f.lastModified() < 6 * 3600000L;
                    if (!fresh) {
                        try {
                            download(loadUrl, f);
                        } catch (Exception e) {
                            // Server down: a guide from earlier today is better than none.
                            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 2 * 86400000L) throw e;
                        }
                    }
                    parse(f, loadUrl);
                } catch (Throwable e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                List<Callback> all;
                boolean changed;
                synchronized (Epg.this) {
                    loading = false;
                    // The profile was switched meanwhile: this result belongs to nobody.
                    changed = !loadUrl.equals(url);
                    if (!changed) error = err;
                    all = new ArrayList<>(waiting);
                    waiting.clear();
                    if (changed) lastAttempt = 0;
                }
                if (changed) {
                    for (Callback one : all) load(one);
                    return;
                }
                for (Callback one : all) one.done(byId.size(), err);
            }
        }, "epg-load").start();
    }

    private File cacheFile(String url) {
        return new File(ctx.getCacheDir(), "guide_" + Math.abs(url.hashCode()) + ".xml");
    }

    private File metaFile(String url) {
        return new File(cacheFile(url).getAbsolutePath() + ".meta");
    }

    private String[] readMeta(String url) {
        try {
            File f = metaFile(url);
            if (!f.exists()) return new String[]{"", ""};
            byte[] data = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            in.read(data); in.close();
            String[] lines = new String(data, "UTF-8").split("\n", -1);
            return new String[]{lines.length > 0 ? lines[0] : "", lines.length > 1 ? lines[1] : ""};
        } catch (Exception e) { return new String[]{"", ""}; }
    }

    private void writeMeta(String url, String etag, String lastModified) {
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(metaFile(url));
            out.write(((etag == null ? "" : etag) + "\n" + (lastModified == null ? "" : lastModified)).getBytes("UTF-8"));
            out.close();
        } catch (Exception ignored) {}
    }

    private void download(String url, File f) throws Exception {
        String[] meta = readMeta(url);
        Http.Conditional cond = Http.viaHosts(url, meta[0], meta[1], 25000);
        if (cond.code == 304) {
            if (f.exists() && f.length() > 0) {
                f.setLastModified(System.currentTimeMillis());
                return;
            }
            // Stale ETag without a cache file: retry unconditionally.
            cond = Http.viaHosts(url, null, null, 25000);
        }
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        InputStream src = Http.maybeGunzip(cond.stream);
        byte[] buf = new byte[65536];
        int n;
        try {
            while ((n = src.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            try { out.close(); } catch (Exception ignored) {}
            try { src.close(); } catch (Exception ignored) {}
        }
        if (f.exists() && !f.delete()) { /* overwrite below */ }
        boolean ok = tmp.renameTo(f);
        if (!ok) {
            java.io.FileOutputStream fallback = new java.io.FileOutputStream(f);
            java.io.FileInputStream tf = new java.io.FileInputStream(tmp);
            try {
                while ((n = tf.read(buf)) > 0) fallback.write(buf, 0, n);
            } finally {
                try { tf.close(); } catch (Exception ignored) {}
                try { fallback.close(); } catch (Exception ignored) {}
            }
            ok = tmp.delete();
        }
        // Only trust the validator once the cache file is complete.
        if (ok && f.exists() && f.length() > 0) writeMeta(url, cond.etag, cond.lastModified);
    }

    /**
     * Programmes ending after now-6 h and starting before now+48 h keep the long
     * description: sport matching also needs tomorrow's fixtures and the guide stays
     * correct after a day in operation. The rest of the window keeps a teaser.
     */
    private static final long LONG_DESC_BACK_MS = 6L * 3600 * 1000;
    private static final long LONG_DESC_AHEAD_MS = 48L * 3600 * 1000;

    private void parse(File f, String forUrl) throws Exception {
        Map<String, List<Models.Program>> newById = new HashMap<>();
        Map<String, List<Models.Program>> newByName = new HashMap<>();
        Map<String, String> names = new java.util.LinkedHashMap<>();   // display name -> channel id
        Map<String, String> logoById = new HashMap<>();

        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);

        // One pass: <channel> blocks give id -> display name, <programme> blocks the
        // programmes. Buffered read, because the parser pulls the reader char by char.
        InputStream in = new FileInputStream(f);
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new InputStreamReader(in, "UTF-8"), 64 * 1024);
            r.mark(1);
            if (r.read() != 0xFEFF) r.reset();   // some guides start with a BOM, which the parser rejects
            p.setInput(r);
            int ev;
            String curChannel = null;
            Models.Program prog = null;
            String progChannel = null;
            long now = System.currentTimeMillis();
            // 1 day back, 3 ahead: guides/now-next only need the coming day or so, and
            // the parsed programmes are the biggest heap consumer on a 32-bit TV.
            long keepFrom = now - 86400000L;
            long keepTo = now + 3 * 86400000L;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String n = p.getName();
                    if ("channel".equals(n)) {
                        curChannel = p.getAttributeValue(null, "id");
                    } else if ("display-name".equals(n)) {
                        if (curChannel != null) {
                            String name = p.nextText();
                            if (name != null && !name.trim().isEmpty()) {
                                // Every display-name counts, not only the last one.
                                if (!names.containsKey(name)) names.put(name, curChannel);
                            }
                        }
                    } else if ("icon".equals(n) && curChannel != null && prog == null) {
                        String src = p.getAttributeValue(null, "src");
                        if (src != null && src.startsWith("http")) logoById.put(curChannel, src);
                    } else if ("programme".equals(n)) {
                        prog = new Models.Program();
                        progChannel = p.getAttributeValue(null, "channel");
                        prog.start = Util.parseXmltvTime(p.getAttributeValue(null, "start"));
                        prog.end = Util.parseXmltvTime(p.getAttributeValue(null, "stop"));
                    } else if (prog != null) {
                        if ("title".equals(n)) {
                            String v = p.nextText();
                            prog.title = v == null ? "" : v;
                        } else if ("desc".equals(n)) {
                            String v = p.nextText();
                            // Full length (600) only near "now": sport matching reads those
                            // texts; the rest of the 4-day window keeps a short teaser.
                            boolean near = prog.end >= now - LONG_DESC_BACK_MS && prog.start <= now + LONG_DESC_AHEAD_MS;
                            int max = near ? 600 : 160;
                            if (v != null && v.length() > max) v = v.substring(0, max) + "…";
                            prog.desc = v == null ? "" : v;
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    String n = p.getName();
                    if ("channel".equals(n)) {
                        curChannel = null;
                    } else if ("programme".equals(n) && prog != null) {
                        if (progChannel != null && prog.start > 0 && prog.end > prog.start
                                && prog.end >= keepFrom && prog.start <= keepTo) {
                            List<Models.Program> bucket = newById.get(progChannel);
                            if (bucket == null) { bucket = new ArrayList<>(); newById.put(progChannel, bucket); }
                            bucket.add(prog);
                        }
                        prog = null;
                    }
                }
            }
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }

        for (List<Models.Program> list : newById.values()) sort(list);
        for (Map.Entry<String, String> e : names.entrySet()) {
            List<Models.Program> list = newById.get(e.getValue());
            // First come first served: "TV4 HD" must not take over from "TV4".
            if (list != null) putNames(newByName, e.getKey(), list);
        }
        for (Map.Entry<String, List<Models.Program>> e : newById.entrySet()) {
            putNames(newByName, e.getKey(), e.getValue());
        }

        Map<String, String> newIcons = new HashMap<>(logoById);
        for (Map.Entry<String, String> e : names.entrySet()) {
            String src = logoById.get(e.getValue()), key = Tidy.key(Tidy.clean(e.getKey()));
            if (src != null && !newIcons.containsKey(key)) newIcons.put(key, src);
        }

        // publish the new guide in one step so readers never see a half-filled map
        synchronized (this) {
            if (!forUrl.equals(url)) return;
            byId = newById;
            byName = newByName;
            icons = newIcons;
            generation++;
            synchronized (resolved) { resolved.clear(); }
            loaded = true;
            loadedAt = System.currentTimeMillis();
        }
        if (!newIcons.isEmpty()) com.npiptv.app.App.get().tidy();
    }

    private volatile Map<String, String> icons = new HashMap<>();

    /** Logos from the guide by channel id and by Tidy.key of the name. */
    Map<String, String> icons() { return icons; }

    private static void putNames(Map<String, List<Models.Program>> out, String name,
                                 List<Models.Program> list) {
        String exact = Util.norm(name), loose = ChannelNames.normalize(name);
        if (!exact.isEmpty() && !out.containsKey(exact)) out.put(exact, list);
        if (!loose.isEmpty() && !out.containsKey(loose)) out.put(loose, list);
    }

    private static void sort(List<Models.Program> list) {
        java.util.Collections.sort(list, new java.util.Comparator<Models.Program>() {
            @Override public int compare(Models.Program a, Models.Program b) { return Long.compare(a.start, b.start); }
        });
    }

    /** Cheap check that avoids the O(n) fuzzy scan for channels without a guide entry. */
    public boolean hasExact(Models.Channel ch) {
        if (!loaded) return false;
        if (ch.epgId != null && !ch.epgId.isEmpty() && byId.containsKey(ch.epgId)) return true;
        if (byName.containsKey(Util.norm(ch.name))) return true;
        if (byName.containsKey(ChannelNames.normalize(ch.name))) return true;
        if (ch.epgId != null && !ch.epgId.isEmpty()
                && (byName.containsKey(Util.norm(ch.epgId))
                    || byName.containsKey(ChannelNames.normalize(ch.epgId)))) return true;
        return false;
    }

    public List<Models.Program> programsFor(Models.Channel ch) {
        // Built once per channel object and reused for every row bind. The key only
        // depends on the channel's own fields, so a guide reload never invalidates it.
        String key = ch.epgKey;
        if (key == null) {
            key = ch.id + "|" + ch.epgId + "|" + ch.name;
            ch.epgKey = key;
        }
        int from = generation;
        synchronized (resolved) {
            if (resolved.containsKey(key)) return resolved.get(key);
        }

        List<Models.Program> list = null;
        if (ch.epgId != null && !ch.epgId.isEmpty()) list = byId.get(ch.epgId);
        if (list == null) list = byName.get(ChannelNames.normalize(ch.name));
        if (list == null) list = byName.get(Util.norm(ch.name));
        if (list == null && ch.epgId != null) list = byName.get(Util.norm(ch.epgId));
        if (list == null && ch.epgId != null) list = byName.get(ChannelNames.normalize(ch.epgId));
        if (list == null) list = new ArrayList<>();
        synchronized (resolved) { if (from == generation) resolved.put(key, list); }
        return list;
    }

    /** Programs overlapping [from, to). Uses a binary search on the sorted list. */
    public List<Models.Program> between(Models.Channel ch, long from, long to) {
        return between(programsFor(ch), from, to);
    }

    /** Every guide entry once: its programmes and the names it is known by. */
    public synchronized java.util.Map<List<Models.Program>, List<String>> entries() {
        java.util.Map<List<Models.Program>, List<String>> out = new java.util.IdentityHashMap<>();
        for (List<Models.Program> list : byId.values()) out.put(list, new ArrayList<String>());
        for (java.util.Map.Entry<String, List<Models.Program>> e : byName.entrySet()) {
            List<String> names = out.get(e.getValue());
            if (names == null) out.put(e.getValue(), names = new ArrayList<>());
            names.add(e.getKey());
        }
        return out;
    }

    /** Programmes of the channel's own guide id; null when the guide does not know the id. */
    public List<Models.Program> byGuideId(Models.Channel ch) {
        return ch.epgId == null || ch.epgId.isEmpty() ? null : byId.get(ch.epgId);
    }

    static List<Models.Program> between(List<Models.Program> all, long from, long to) {
        List<Models.Program> out = new ArrayList<>();
        if (all.isEmpty()) return out;
        int lo = 0, hi = all.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (all.get(mid).end <= from) lo = mid + 1;
            else hi = mid;
        }
        for (int i = lo; i < all.size(); i++) {
            Models.Program p = all.get(i);
            if (p.start >= to) break;
            if (p.end > from) out.add(p);
        }
        return out;
    }

    public Models.Program now(Models.Channel ch) {
        long t = System.currentTimeMillis();
        List<Models.Program> list = programsFor(ch);
        int idx = firstStartAfter(list, t) - 1;
        for (int i = idx; i >= 0 && i >= idx - 4; i--) {
            Models.Program p = list.get(i);
            if (p.isNow(t)) return p;
        }
        return null;
    }

    public Models.Program next(Models.Channel ch) {
        long t = System.currentTimeMillis();
        List<Models.Program> list = programsFor(ch);
        int idx = firstStartAfter(list, t);
        return idx >= 0 && idx < list.size() ? list.get(idx) : null;
    }

    private static int firstStartAfter(List<Models.Program> list, long t) {
        int lo = 0, hi = list.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (list.get(mid).start <= t) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }
}
