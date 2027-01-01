package com.npiptv.app.data;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Local persistence: profiles, favorites, resume points, recent channels, settings. */
public final class Store {
    private static Store instance;

    private final SharedPreferences sp;
    private final java.io.File filesDir;
    private String healthPrefixCache;
    private final java.util.Map<String, java.util.Map<String, String>> hiddenCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private int hiddenVersion;

    /** Bumped by every preference change except the health bookkeeping keys. */
    private final java.util.concurrent.atomic.AtomicInteger settingsVersion =
            new java.util.concurrent.atomic.AtomicInteger();
    private final SharedPreferences.OnSharedPreferenceChangeListener changeListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
                    if (isHealthKey(key)) return;
                    settingsVersion.incrementAndGet();
                }
            };

    /**
     * Health bookkeeping written while a test runs: "health_<12 hex>_cursor|_total|_updated"
     * and "health_done_<prefix>". Everything else (also health_timeout, health_groups_...,
     * which the settings page shows) counts as a setting change.
     */
    private static boolean isHealthKey(String key) {
        if (key == null) return false;
        if (key.startsWith("health_done_")) return true;
        return key.matches("health_[0-9a-f]{12}_(cursor|total|updated)");
    }

    public int settingsVersion() { return settingsVersion.get(); }

    private Store(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("np_iptv", Context.MODE_PRIVATE);
        filesDir = c.getApplicationContext().getFilesDir();
        // SharedPreferences keeps listeners weakly: the field above holds it.
        sp.registerOnSharedPreferenceChangeListener(changeListener);
        splitPerSource();
    }

    public static synchronized Store get(Context c) {
        if (instance == null) instance = new Store(c);
        return instance;
    }

    /* ---------------- profiles ---------------- */

    /** Parsed profile list, keyed on the stored JSON string (any write invalidates it). */
    private String profilesRaw;
    private List<Models.Profile> profilesParsed = new ArrayList<>();

    /** Returns copies: callers edit the profiles they get and save the list back. */
    public synchronized List<Models.Profile> profiles() {
        String raw = sp.getString("profiles", "[]");
        if (!raw.equals(profilesRaw)) {
            List<Models.Profile> parsed = new ArrayList<>();
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Models.Profile p = new Models.Profile();
                    p.kind = o.optString("kind", "xtream");
                    p.name = o.optString("name", "");
                    p.server = o.optString("server", "");
                    p.user = o.optString("user", "");
                    p.pass = o.optString("pass", "");
                    p.m3uUrl = o.optString("m3uUrl", "");
                    p.epgUrl = o.optString("epgUrl", "");
                    parsed.add(p);
                }
            } catch (Exception ignored) {}
            profilesParsed = parsed;
            profilesRaw = raw;
        }
        List<Models.Profile> out = new ArrayList<>(profilesParsed.size());
        for (Models.Profile src : profilesParsed) {
            Models.Profile p = new Models.Profile();
            p.kind = src.kind; p.name = src.name; p.server = src.server; p.user = src.user;
            p.pass = src.pass; p.m3uUrl = src.m3uUrl; p.epgUrl = src.epgUrl;
            out.add(p);
        }
        return out;
    }

    public Models.Profile active() {
        List<Models.Profile> list = profiles();
        if (list.isEmpty()) return null;
        int i = sp.getInt("profile_index", 0);
        if (i < 0 || i >= list.size()) i = 0;
        return list.get(i);
    }

    public void addProfile(Models.Profile p) {
        List<Models.Profile> list = profiles();
        list.add(p);
        saveProfiles(list);
        sp.edit().putInt("profile_index", list.size() - 1).apply();
        healthPrefixCache = null;
        hiddenCache.clear();
        hiddenVersion++;
    }

    /** Replaces the active profile in place (host, name, user, EPG link...). */
    public void updateActiveProfile(Models.Profile p) {
        List<Models.Profile> list = profiles();
        int i = sp.getInt("profile_index", 0);
        if (i < 0 || i >= list.size()) return;
        if (p == null) return;
        moveSource(prefixOf(list.get(i)), prefixOf(p));
        list.set(i, p);
        saveProfiles(list);
        healthPrefixCache = null;
        hiddenCache.clear();
        hiddenVersion++;
    }

    public void removeProfile(int index) {
        List<Models.Profile> list = profiles();
        Models.Profile removed = null;
        int active = sp.getInt("profile_index", 0);
        if (index >= 0 && index < list.size()) removed = list.remove(index);
        saveProfiles(list);
        // Removing another source must not switch the active one.
        if (index == active) active = 0;
        else if (index < active) active--;
        sp.edit().putInt("profile_index", Math.max(0, active)).apply();
        if (removed != null && !sharesCatalogue(list, removed)) {
            // Free the old account's catalogue rows/cache files (off the UI thread;
            // the DELETE can wait for a running import).
            final Models.Profile gone = removed;
            new Thread(new Runnable() {
                @Override public void run() { XtreamSource.purgeStorage(gone); }
            }, "np-purge").start();
        }
        healthPrefixCache = null;
        hiddenCache.clear();
        hiddenVersion++;
    }

    /** True when a remaining profile has the same catalogue key (Xtream: server/user/kind, M3U: playlist URL). */
    private static boolean sharesCatalogue(List<Models.Profile> remaining, Models.Profile gone) {
        String key = XtreamSource.cacheKeyFor(gone);
        for (Models.Profile other : remaining) {
            if (other != null && key.equals(XtreamSource.cacheKeyFor(other))) {
                return true;
            }
        }
        return false;
    }

    public void setActiveEpgUrl(String url) {
        List<Models.Profile> list = profiles();
        int i = sp.getInt("profile_index", 0);
        if (i < 0 || i >= list.size()) return;
        list.get(i).epgUrl = url == null ? "" : url.trim();
        saveProfiles(list);
    }

    public void setActiveIndex(int index) {
        sp.edit().putInt("profile_index", Math.max(0, index)).apply();
        healthPrefixCache = null;
        hiddenCache.clear();
        hiddenVersion++;
    }

    private void saveProfiles(List<Models.Profile> list) {
        JSONArray arr = new JSONArray();
        for (Models.Profile p : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("kind", p.kind);
                o.put("name", p.name);
                o.put("server", p.server);
                o.put("user", p.user);
                o.put("pass", p.pass);
                o.put("m3uUrl", p.m3uUrl);
                o.put("epgUrl", p.epgUrl);
            } catch (Exception ignored) {}
            arr.put(o);
        }
        sp.edit().putString("profiles", arr.toString()).apply();
    }

    /* ---------------- favorites ---------------- */

    private static String favKey(String type, String id) { return type + ":" + id; }

    public boolean isFavorite(String type, String id) {
        return sp.getStringSet(own("favorites"), new HashSet<String>()).contains(favKey(type, id));
    }

    /** Ids of all favourites of one type, as one set (for per-row lookups while binding). */
    public Set<String> favoriteIds(String type) {
        Set<String> out = new HashSet<>();
        String prefix = type + ":";
        for (String k : sp.getStringSet(own("favorites"), new HashSet<String>())) {
            if (k.startsWith(prefix)) out.add(k.substring(prefix.length()));
        }
        return out;
    }

    public boolean toggleFavorite(String type, String id) {
        Set<String> set = new HashSet<>(sp.getStringSet(own("favorites"), new HashSet<String>()));
        String k = favKey(type, id);
        boolean now;
        if (set.contains(k)) { set.remove(k); now = false; } else { set.add(k); now = true; }
        sp.edit().putStringSet(own("favorites"), set).apply();
        if (!now && "live".equals(type)) setOwnNumber(id, "");
        return now;
    }

    /** The viewer's own order of the favourite channels, empty = by name. */
    public List<String> favoriteOrder() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString(own("favorite_order"), "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (org.json.JSONException ignored) {}
        return out;
    }

    public void setFavoriteOrder(List<String> ids) {
        sp.edit().putString(own("favorite_order"), new JSONArray(ids).toString()).apply();
    }

    /** Country whose channels come first in the sports guide, "" = by language. */
    public String guideCountry() { return sp.getString("guide_country", ""); }
    public void setGuideCountry(String code) { sp.edit().putString("guide_country", code).apply(); }

    /** The same, never empty. The matches come from a Swedish site, so Sweden unless something else is known. */
    public String homeCountry() {
        String chosen = guideCountry();
        return !chosen.isEmpty() ? chosen : "pl".equals(Lang.current()) ? "pl" : "se";
    }

    /** Countries in the order the sports guide lists their channels. */
    public List<String> guideOrder() { return MatchResolver.order(guideCountry(), categoryFilter(), homeCountry()); }

    /* ---------------- own channel numbers ---------------- */

    /** Off: the number keys only know the provider's numbers. */
    public boolean ownNumbersOn() { return sp.getBoolean("own_numbers_on", false); }
    public void setOwnNumbersOn(boolean v) { sp.edit().putBoolean("own_numbers_on", v).apply(); }

    /** Channel id to number, for favourites that were given one; empty while the setting is off. */
    public Map<String, String> ownNumbers() {
        Map<String, String> out = new HashMap<>();
        if (!ownNumbersOn()) return out;
        JSONObject o = savedNumbers();
        for (Iterator<String> it = o.keys(); it.hasNext(); ) { String id = it.next(); out.put(id, o.optString(id)); }
        return out;
    }

    /** A number belongs to one channel: the one that had it loses it. Empty = none. */
    public void setOwnNumber(String id, String number) {
        JSONObject o = savedNumbers(), left = new JSONObject();
        try {
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String other = it.next();
                if (!other.equals(id) && !o.optString(other).equals(number)) left.put(other, o.optString(other));
            }
            if (!number.isEmpty()) left.put(id, number);
        } catch (org.json.JSONException e) { return; }
        sp.edit().putString(own("own_numbers"), left.toString()).apply();
    }

    private JSONObject savedNumbers() {
        try { return new JSONObject(sp.getString(own("own_numbers"), "{}")); }
        catch (org.json.JSONException e) { return new JSONObject(); }
    }

    /* ---------------- own channel order ---------------- */

    /** "Put this channel right after (before) that one", among the channels of some groups (null = all). */
    public static final class Move {
        public final List<String> groups;
        public final String id, anchor;
        public final boolean after;
        public Move(List<String> groups, String id, String anchor, boolean after) {
            this.groups = groups; this.id = id; this.anchor = anchor; this.after = after;
        }
    }

    /** Every move of a source, oldest first; an import does them again. */
    List<Move> channelMoves(Models.Profile p) {
        List<Move> out = new ArrayList<>();
        try {
            JSONArray all = new JSONArray(sp.getString("channel_moves_" + prefixOf(p), "[]"));
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                JSONArray g = o.optJSONArray("groups");
                List<String> groups = g == null ? null : new ArrayList<String>();
                for (int k = 0; g != null && k < g.length(); k++) groups.add(g.getString(k));
                out.add(new Move(groups, o.getString("id"), o.getString("anchor"), o.getBoolean("after")));
            }
        } catch (org.json.JSONException ignored) {}
        return out;
    }

    // shortcut: the list of moves only grows (about 80 bytes each), store the finished order if anyone makes thousands
    synchronized void addChannelMove(Models.Profile p, Move m) {
        String key = "channel_moves_" + prefixOf(p);
        try {
            JSONArray all = new JSONArray(sp.getString(key, "[]"));
            JSONObject o = new JSONObject().put("id", m.id).put("anchor", m.anchor).put("after", m.after);
            if (m.groups != null) o.put("groups", new JSONArray(m.groups));
            // The same channel moved on within the same group: only the last place counts.
            JSONObject last = all.optJSONObject(all.length() - 1);
            boolean again = last != null && m.groups != null && m.groups.size() == 1 && m.id.equals(last.optString("id"))
                    && String.valueOf(o.opt("groups")).equals(String.valueOf(last.opt("groups")));
            all.put(again ? all.length() - 1 : all.length(), o);
            sp.edit().putString(key, all.toString()).apply();
        } catch (org.json.JSONException ignored) {}
    }

    public Set<String> favoriteKeys() {
        return new HashSet<>(sp.getStringSet(own("favorites"), new HashSet<String>()));
    }

    public int favoriteCount(String type) {
        int n = 0;
        for (String k : sp.getStringSet(own("favorites"), new HashSet<String>()))
            if (k.startsWith(type + ":")) n++;
        return n;
    }

    /* ---------------- resume points ---------------- */

    /** A stream that stops with less than this left is over, it did not break off. */
    public static final long OVER_MS = 30_000;

    /** The episode of a series watched last, or the one after it when that was seen to the end. */
    public Models.Progress lastEpisode(String seriesId) {
        if (seriesId == null || seriesId.isEmpty()) return null;
        for (Models.Progress p : progressList()) if (seriesId.equals(p.seriesId)) return p;
        return null;
    }

    public Marks marks(String seriesId) {
        Marks m = new Marks();
        try {
            JSONObject o = new JSONObject(sp.getString(own("marks"), "{}")).optJSONObject(seriesId);
            if (o != null) { m.from = o.optLong("from"); m.to = o.optLong("to"); m.credits = o.optLong("credits"); }
        } catch (Exception ignored) {}
        return m;
    }

    public void setMarks(String seriesId, Marks m) {
        try {
            JSONObject all = new JSONObject(sp.getString(own("marks"), "{}"));
            all.put(seriesId, new JSONObject().put("from", m.from).put("to", m.to).put("credits", m.credits));
            sp.edit().putString(own("marks"), all.toString()).apply();
        } catch (Exception ignored) {}
    }

    public Models.Progress progress(String key) {
        try {
            JSONObject all = new JSONObject(sp.getString(own("progress"), "{}"));
            if (!all.has(key)) return null;
            return progressFromJson(all.getJSONObject(key));
        } catch (Exception e) { return null; }
    }

    /** @param endMs with less than this left the title counts as watched */
    public void saveProgress(Models.Progress p, long endMs) {
        try {
            JSONObject all = new JSONObject(sp.getString(own("progress"), "{}"));
            p.updated = System.currentTimeMillis();
            if (p.duration > 0 && p.position > p.duration - endMs) {
                all.remove(p.key);
            } else {
                all.put(p.key, progressToJson(p));
            }
            // keep the store bounded
            if (all.length() > 120) {
                List<String> keys = new ArrayList<>();
                Iterator<String> it = all.keys();
                while (it.hasNext()) keys.add(it.next());
                Collections.sort(keys, new Comparator<String>() {
                    @Override public int compare(String a, String b) {
                        long ta = all.optJSONObject(a) != null ? all.optJSONObject(a).optLong("updated") : 0;
                        long tb = all.optJSONObject(b) != null ? all.optJSONObject(b).optLong("updated") : 0;
                        return Long.compare(ta, tb);
                    }
                });
                for (int i = 0; i < keys.size() - 100; i++) all.remove(keys.get(i));
            }
            sp.edit().putString(own("progress"), all.toString()).apply();
        } catch (Exception ignored) {}
    }

    public List<Models.Progress> progressList() {
        List<Models.Progress> out = new ArrayList<>();
        try {
            JSONObject all = new JSONObject(sp.getString(own("progress"), "{}"));
            Iterator<String> it = all.keys();
            while (it.hasNext()) {
                JSONObject o = all.optJSONObject(it.next());
                if (o != null) out.add(progressFromJson(o));
            }
        } catch (Exception ignored) {}
        Collections.sort(out, new Comparator<Models.Progress>() {
            @Override public int compare(Models.Progress a, Models.Progress b) {
                return Long.compare(b.updated, a.updated);
            }
        });
        return out;
    }

    public void clearProgress() { sp.edit().remove(own("progress")).apply(); }

    private static JSONObject progressToJson(Models.Progress p) {
        JSONObject o = new JSONObject();
        try {
            o.put("key", p.key); o.put("type", p.type); o.put("id", p.id);
            o.put("series", p.seriesId);
            o.put("title", p.title); o.put("subtitle", p.subtitle);
            o.put("logo", p.logo); o.put("url", p.url); o.put("ext", p.ext);
            o.put("position", p.position); o.put("duration", p.duration);
            o.put("updated", p.updated);
        } catch (Exception ignored) {}
        return o;
    }

    private static Models.Progress progressFromJson(JSONObject o) {
        Models.Progress p = new Models.Progress();
        p.key = o.optString("key"); p.type = o.optString("type"); p.id = o.optString("id");
        p.seriesId = o.optString("series");
        p.title = o.optString("title"); p.subtitle = o.optString("subtitle");
        p.logo = o.optString("logo"); p.url = o.optString("url"); p.ext = o.optString("ext", "mp4");
        p.position = o.optLong("position"); p.duration = o.optLong("duration");
        p.updated = o.optLong("updated");
        return p;
    }

    /* ---------------- recent channels ---------------- */

    public void addRecent(Models.Channel ch) {
        try {
            JSONArray arr = new JSONArray(sp.getString(own("recent"), "[]"));
            JSONArray out = new JSONArray();
            JSONObject o = new JSONObject();
            o.put("id", ch.id); o.put("name", ch.name); o.put("logo", ch.logo);
            o.put("group", ch.group); o.put("num", ch.num); o.put("epgId", ch.epgId);
            o.put("archive", ch.archive); o.put("url", ch.url);
            out.put(o);
            for (int i = 0; i < arr.length() && out.length() < 20; i++) {
                JSONObject old = arr.getJSONObject(i);
                if (!ch.id.equals(old.optString("id"))) out.put(old);
            }
            sp.edit().putString(own("recent"), out.toString()).apply();
        } catch (Exception ignored) {}
    }

    public List<Models.Channel> recent() {
        List<Models.Channel> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp.getString(own("recent"), "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Models.Channel c = new Models.Channel();
                c.id = o.optString("id"); c.name = o.optString("name");
                c.logo = o.optString("logo"); c.group = o.optString("group");
                c.num = o.optString("num"); c.epgId = o.optString("epgId");
                c.archive = o.optBoolean("archive"); c.url = o.optString("url");
                out.add(c);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /* ---------------- settings ---------------- */

    public int themeIndex() { return sp.getInt("theme", 0); }
    public void setThemeIndex(int i) { sp.edit().putInt("theme", i).apply(); }

    public int accentIndex() { return sp.getInt("accent", 0); }
    public void setAccentIndex(int i) { sp.edit().putInt("accent", i).apply(); }

    /** versionCode whose "Vad är nytt?" box has been handled (0 = none). */
    public int lastSeenUpdateNotes() { return sp.getInt("update_notes_seen", 0); }
    public void setLastSeenUpdateNotes(int versionCode) {
        sp.edit().putInt("update_notes_seen", versionCode).apply();
    }

    /** Saved release notes for the installed version, readable offline. */
    public String updateNotes() { return sp.getString("update_notes_text", ""); }
    public String updateNotesVersion() { return sp.getString("update_notes_version", ""); }
    public void setUpdateNotes(String versionName, String notes) {
        sp.edit().putString("update_notes_version", versionName == null ? "" : versionName)
                .putString("update_notes_text", notes == null ? "" : notes).apply();
    }

    private static final String DEFAULT_SPORTS =
            "football,hockey,handball,innebandy,basket,amfootball,motorsport,tennis,golf,vintersport";

    /** Comma separated sport ids shown as sections. Default: the sports Swedish channels show most. */
    public String sportSections() { return sp.getString("sport_sections", DEFAULT_SPORTS); }
    public void setSportSections(String csv) {
        sp.edit().putString("sport_sections", csv == null ? "football" : csv).apply();
    }

    /** Category filter for live TV; kept on the legacy key so old settings survive. */
    public String categoryFilter() { return categoryFilter("live"); }

    /** Per-kind filter so a live-TV filter cannot empty the VOD lists. */
    public String categoryFilter(String kind) {
        if (kind == null || kind.isEmpty() || "live".equals(kind)) {
            return sp.getString("category_filter_" + healthPrefix(), "");
        }
        return sp.getString("category_filter_" + kind + "_" + healthPrefix(), "");
    }

    public void setCategoryFilter(String f) { setCategoryFilter("live", f); }

    public void setCategoryFilter(String kind, String f) {
        String key = (kind == null || kind.isEmpty() || "live".equals(kind))
                ? "category_filter_" + healthPrefix()
                : "category_filter_" + kind + "_" + healthPrefix();
        sp.edit().putString(key, f == null ? "" : f.trim()).apply();
    }

    /** Live categories tvmatchen is allowed to link channels from (empty = all). */
    public java.util.Set<String> sportGuideGroups() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    sp.getString("sport_guide_groups_" + healthPrefix(), "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String v = arr.optString(i, "");
                if (!v.isEmpty()) out.add(v);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void setSportGuideGroups(java.util.Collection<String> ids) {
        org.json.JSONArray arr = new org.json.JSONArray();
        if (ids != null) {
            for (String id : ids) if (id != null && !id.isEmpty()) arr.put(id);
        }
        sp.edit().putString("sport_guide_groups_" + healthPrefix(), arr.toString()).apply();
    }

    /** Manual match -> channel binding (per profile), used as the final safety net. */
    public String manualChannelId(String matchKey) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("match_channels_" + healthPrefix(), "{}"));
            org.json.JSONObject one = o.optJSONObject(matchKey);
            return one == null ? "" : one.optString("id", "");
        } catch (Exception e) { return ""; }
    }

    public String manualChannelName(String matchKey) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("match_channels_" + healthPrefix(), "{}"));
            org.json.JSONObject one = o.optJSONObject(matchKey);
            return one == null ? "" : one.optString("name", "");
        } catch (Exception e) { return ""; }
    }

    /** Stream URL saved with the link ("" for links stored before URLs were kept). */
    public String manualChannelUrl(String matchKey) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("match_channels_" + healthPrefix(), "{}"));
            org.json.JSONObject one = o.optJSONObject(matchKey);
            return one == null ? "" : one.optString("url", "");
        } catch (Exception e) { return ""; }
    }

    /**
     * Alternative key for a manual link (title + start minute). A match can come
     * from two feeds (tvmatchen / ESPN backup) with different {@code key()}s, so
     * links are stored under both and read with this as fallback.
     */
    public static String manualKeyAlt(FootballFeed.Match m) {
        return Util.norm(m.title) + "|" + (m.start / 60000L);
    }

    /** Key that actually holds the manual link for {@code m} ("" if none). */
    private String manualKeyFor(FootballFeed.Match m) {
        if (m == null) return "";
        String k = m.key();
        String id = manualChannelId(k);
        if (id != null && !id.isEmpty()) return k;
        // Matches with a tvmatchen fixture id have a unique key; the title+minute
        // fallback could collide with another match, so never read it for them.
        if (m.fixtureId > 0) return "";
        String alt = manualKeyAlt(m);
        id = manualChannelId(alt);
        return id != null && !id.isEmpty() ? alt : "";
    }

    /** Manual channel id for a match, trying {@code key()} then the alternative key. */
    public String manualChannelIdFor(FootballFeed.Match m) {
        String k = manualKeyFor(m);
        return k.isEmpty() ? "" : manualChannelId(k);
    }

    public String manualChannelNameFor(FootballFeed.Match m) {
        String k = manualKeyFor(m);
        return k.isEmpty() ? "" : manualChannelName(k);
    }

    public String manualChannelUrlFor(FootballFeed.Match m) {
        String k = manualKeyFor(m);
        return k.isEmpty() ? "" : manualChannelUrl(k);
    }

    /** Store (or clear, when id is empty) the link under both keys. */
    public void setManualChannelFor(FootballFeed.Match m, String id, String name) {
        setManualChannelFor(m, id, name, "");
    }

    /** As above, also keeping the stream URL so the link plays without a catalogue lookup. */
    public void setManualChannelFor(FootballFeed.Match m, String id, String name, String url) {
        if (m == null) return;
        String k = m.key();
        String alt = manualKeyAlt(m);
        setManualChannel(k, id, name, url);
        if (!alt.equals(k)) setManualChannel(alt, id, name, url);
    }

    private int manualVersion;

    /** Download movies/series catalogues quietly after start (default on). */
    public boolean bgCatalog() { return sp.getBoolean("bg_catalog", true); }

    public void setBgCatalog(boolean on) { sp.edit().putBoolean("bg_catalog", on).apply(); }

    /* ---- small generic cache (category lists) ---- */

    public String cacheGet(String key) {
        try { return sp.getString("cache_" + key, ""); } catch (Exception e) { return ""; }
    }

    public long cacheAt(String key) {
        return sp.getLong("cache_at_" + key, 0);
    }

    public void cachePut(String key, String value) {
        sp.edit().putString("cache_" + key, value == null ? "" : value)
                .putLong("cache_at_" + key, System.currentTimeMillis()).apply();
    }

    /* ---- manually picked groups per section (live | movies | series) ---- */

    public java.util.Set<String> pickedGroups(String kind) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(
                    sp.getString("picked_" + kind + "_" + healthPrefix(), "[]"));
            for (int i = 0; i < a.length(); i++) {
                String id = a.optString(i, "");
                if (!id.isEmpty()) out.add(id);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** Sort order of Filmer/Serier (VodFilter.DEFAULT, RATING or YEAR). */
    public int vodSort(String kind) { return sp.getInt("vod_sort_" + kind + "_" + healthPrefix(), 0) % 3; }

    public void setVodSort(String kind, int sort) {
        sp.edit().putInt("vod_sort_" + kind + "_" + healthPrefix(), sort).apply();
    }

    public void setPickedGroups(String kind, java.util.Set<String> ids) {
        org.json.JSONArray a = new org.json.JSONArray();
        if (ids != null) for (String id : ids) if (id != null && !id.isEmpty()) a.put(id);
        sp.edit().putString("picked_" + kind + "_" + healthPrefix(), a.toString()).apply();
    }

    /* ---- catalogue import stats (feeds the "ca X s kvar" estimate) ---- */

    public int catalogRows(String kind) {
        return sp.getInt("catalog_rows_" + kind, 0);
    }

    public long catalogMs(String kind) {
        return sp.getLong("catalog_ms_" + kind, 0);
    }

    public void setCatalogStats(String kind, int rows, long ms) {
        sp.edit().putInt("catalog_rows_" + kind, rows)
                .putLong("catalog_ms_" + kind, ms).apply();
    }

    /* ---- stream fallback (per profile): extra hosts for the same provider ---- */

    public boolean streamFallback() {
        return sp.getBoolean("stream_fallback_" + healthPrefix(), true);
    }

    public void setStreamFallback(boolean on) {
        sp.edit().putBoolean("stream_fallback_" + healthPrefix(), on).apply();
    }

    public java.util.List<String> fallbackHosts() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    sp.getString("fallback_hosts_" + healthPrefix(), "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String h = arr.optString(i, "");
                if (!h.isEmpty()) out.add(h);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void setFallbackHosts(java.util.List<String> hosts) {
        org.json.JSONArray arr = new org.json.JSONArray();
        if (hosts != null) {
            for (String h : hosts) {
                String clean = Util.normalizeServer(h);
                if (!clean.isEmpty()) arr.put(clean);
            }
        }
        sp.edit().putString("fallback_hosts_" + healthPrefix(), arr.toString()).apply();
    }

    public void addFallbackHost(String host) {
        java.util.List<String> list = fallbackHosts();
        String clean = Util.normalizeServer(host);
        if (clean.isEmpty()) return;
        for (String h : list) if (h.equalsIgnoreCase(clean)) return;
        list.add(clean);
        setFallbackHosts(list);
    }

    public void removeFallbackHost(int index) {
        java.util.List<String> list = fallbackHosts();
        if (index < 0 || index >= list.size()) return;
        list.remove(index);
        setFallbackHosts(list);
    }

    /** Last host that actually played something, per profile. */
    public String lastGoodHost() {
        return sp.getString("last_good_host_" + healthPrefix(), "");
    }

    public void setLastGoodHost(String host) {
        String h = Util.normalizeServer(host);
        if (h.equalsIgnoreCase(lastGoodHost())) return;
        sp.edit().putString("last_good_host_" + healthPrefix(), h).apply();
    }

    /** The address on every host to try, best first; only {@code url} when the fallback is off. */
    public java.util.List<String> hostUrls(String item, String url) {
        java.util.List<String> hosts = streamFallback() ? fallbackHosts()
                : java.util.Collections.<String>emptyList();
        java.util.List<String> bad = new java.util.ArrayList<>();
        if (!hosts.isEmpty()) {
            String origin = Util.hostOf(url);
            if (hostBad(origin)) bad.add(origin);
            for (String h : hosts) if (hostBad(h)) bad.add(h);
        }
        return HostPlan.order(url, workingHost(item), lastGoodHost(), hosts, bad);
    }

    public interface Request<T> { T at(String url) throws java.io.IOException; }

    /** Runs a request on the reserve hosts too when the provider's own host is down. */
    public <T> T viaHosts(String url, Request<T> request) throws java.io.IOException {
        Models.Profile p = active();
        // The hosts belong to the active source: never send another provider's login to them.
        String own = p == null ? "" : Util.hostOf(p.isXtream() ? Util.normalizeServer(p.server) : p.m3uUrl);
        List<String> urls = !own.isEmpty() && own.equalsIgnoreCase(Util.hostOf(url)) ? hostUrls("", url)
                : java.util.Collections.singletonList(url);
        List<String> failed = new ArrayList<>();
        java.io.IOException first = null;
        for (String u : urls) {
            try {
                T answer = request.at(u);
                // Marked only when another host answers: without network they all fail.
                for (String f : failed) markHostBad(f);
                if (!failed.isEmpty()) setLastGoodHost(Util.hostOf(u));
                return answer;
            } catch (java.io.IOException e) {
                if (!HostPlan.down(e, 0)) throw e;
                if (first == null) first = e;
                failed.add(Util.hostOf(u));
            }
        }
        throw first;
    }

    /** Hosts that did not answer recently (30 min); they are tried last. */
    public boolean hostBad(String host) {
        String h = Util.normalizeServer(host);
        if (h.isEmpty()) return false;
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("bad_hosts_" + healthPrefix(), "{}"));
            long at = o.optLong(h, 0);
            return at > 0 && System.currentTimeMillis() - at < 30 * 60 * 1000L;
        } catch (Exception e) { return false; }
    }

    public void markHostBad(String host) {
        String h = Util.normalizeServer(host);
        if (h.isEmpty()) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("bad_hosts_" + healthPrefix(), "{}"));
            if (o.length() > 40) o = new org.json.JSONObject();
            o.put(h, System.currentTimeMillis());
            sp.edit().putString("bad_hosts_" + healthPrefix(), o.toString()).apply();
        } catch (Exception ignored) {}
    }

    public void markHostGood(String host) {
        String h = Util.normalizeServer(host);
        if (h.isEmpty()) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("bad_hosts_" + healthPrefix(), "{}"));
            if (!o.has(h)) return;
            o.remove(h);
            sp.edit().putString("bad_hosts_" + healthPrefix(), o.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** {@code item} plays from this address: start there next time. */
    public void hostWorked(String item, String url, String playedUrl) {
        String base = Util.hostOf(playedUrl);
        setWorkingHost(item, base.equalsIgnoreCase(Util.hostOf(url)) ? "" : base);
        setLastGoodHost(base);
        markHostGood(base);
    }

    /** Which fallback host worked last for a channel, so zapping starts there. */
    public String workingHost(String channelId) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("fallback_ok_" + healthPrefix(), "{}"));
            return o.optString(channelId, "");
        } catch (Exception e) { return ""; }
    }

    public void setWorkingHost(String channelId, String host) {
        if (channelId == null || channelId.isEmpty()) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("fallback_ok_" + healthPrefix(), "{}"));
            if (host == null || host.isEmpty()) o.remove(channelId);
            else o.put(channelId, host);
            // Keep the map small; it is only a shortcut, not a database.
            if (o.length() > 400) {
                java.util.Iterator<String> it = o.keys();
                java.util.List<String> drop = new java.util.ArrayList<>();
                while (it.hasNext() && drop.size() < o.length() - 400) drop.add(it.next());
                for (String k : drop) o.remove(k);
            }
            sp.edit().putString("fallback_ok_" + healthPrefix(), o.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** When the last full channel test finished for this profile (0 = never). */
    public long healthCompletedAt() {
        return sp.getLong("health_done_" + healthPrefix(), 0L);
    }

    public void setHealthCompletedAt(long at) {
        sp.edit().putLong("health_done_" + healthPrefix(), at).apply();
    }

    /** Category ids the channel test should run on; empty means "per the filter". */
    public java.util.Set<String> healthGroups() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    sp.getString("health_groups_" + healthPrefix(), "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String id = arr.optString(i, "");
                if (!id.isEmpty()) out.add(id);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void setHealthGroups(java.util.Set<String> ids) {
        org.json.JSONArray arr = new org.json.JSONArray();
        if (ids != null) for (String id : ids) if (id != null && !id.isEmpty()) arr.put(id);
        sp.edit().putString("health_groups_" + healthPrefix(), arr.toString()).apply();
    }

    /** Bumped on every manual match link so open screens know to re-resolve. */
    public int manualVersion() { return manualVersion; }

    public void setManualChannel(String matchKey, String id, String name) {
        setManualChannel(matchKey, id, name, "");
    }

    public void setManualChannel(String matchKey, String id, String name, String url) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(
                    sp.getString("match_channels_" + healthPrefix(), "{}"));
            if (id == null || id.isEmpty()) {
                o.remove(matchKey);
            } else {
                org.json.JSONObject one = new org.json.JSONObject();
                one.put("id", id);
                one.put("name", name == null ? "" : name);
                if (url != null && !url.isEmpty()) one.put("url", url);
                o.put(matchKey, one);
            }
            sp.edit().putString("match_channels_" + healthPrefix(), o.toString()).apply();
            manualVersion++;
        } catch (Exception ignored) {}
    }

    private String hiddenKey(String type) { return "hidden_" + type + "_" + healthPrefix(); }

    public int hiddenVersion() { return hiddenVersion; }

    public java.util.Map<String, String> hidden(String type) {
        String key = hiddenKey(type);
        java.util.Map<String, String> cached = hiddenCache.get(key);
        if (cached != null) return new java.util.LinkedHashMap<>(cached);
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        try {
            JSONObject o = new JSONObject(sp.getString(key, "{}"));
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String id = it.next();
                out.put(id, o.optString(id, id));
            }
        } catch (Exception ignored) {}
        hiddenCache.put(key, out);
        return new java.util.LinkedHashMap<>(out);
    }

    public boolean isHidden(String type, String id) {
        return hidden(type).containsKey(id);
    }

    public void hide(String type, String id, String name) {
        try {
            JSONObject o = new JSONObject(sp.getString(hiddenKey(type), "{}"));
            o.put(id, name == null ? id : name);
            sp.edit().putString(hiddenKey(type), o.toString()).apply();
            hiddenCache.remove(hiddenKey(type));
            hiddenVersion++;
        } catch (Exception ignored) {}
    }

    public void unhide(String type, String id) {
        try {
            JSONObject o = new JSONObject(sp.getString(hiddenKey(type), "{}"));
            o.remove(id);
            sp.edit().putString(hiddenKey(type), o.toString()).apply();
            hiddenCache.remove(hiddenKey(type));
            hiddenVersion++;
        } catch (Exception ignored) {}
    }

    public void clearHidden(String type) {
        sp.edit().putString(hiddenKey(type), "{}").apply();
        hiddenCache.remove(hiddenKey(type));
        hiddenVersion++;
    }

    public int hiddenCount(String type) { return hidden(type).size(); }

    public boolean showWomenMatches() { return sp.getBoolean("show_women_matches", true); }
    public void setShowWomenMatches(boolean v) { sp.edit().putBoolean("show_women_matches", v).apply(); }

    public String preferredAudio() { return sp.getString("pref_audio", ""); }
    public void setPreferredAudio(String lang) { sp.edit().putString("pref_audio", lang == null ? "" : lang).apply(); }

    /** 0 fit, 1 zoom, 2 fill */
    public int aspectIndex() { return sp.getInt("aspect", 0); }
    public void setAspectIndex(int i) { sp.edit().putInt("aspect", i).apply(); }

    public boolean showClock() { return sp.getBoolean("clock", true); }
    public void setShowClock(boolean v) { sp.edit().putBoolean("clock", v).apply(); }

    public boolean resumeEnabled() { return sp.getBoolean("resume", true); }
    public void setResume(boolean v) { sp.edit().putBoolean("resume", v).apply(); }

    /** The channel lists read their rows again when they are shown next. */
    public void touchHidden() { hiddenVersion++; }

    /** Clean names, no duplicates or dead channels, see Tidy. */
    public boolean tidyList() { return sp.getBoolean("tidy_list", false); }
    public void setTidyList(boolean v) { sp.edit().putBoolean("tidy_list", v).apply(); }

    /** Matches from the sport guide play as close to live as the stream allows, see CatchUp. */
    public boolean lowDelay() { return sp.getBoolean("low_delay", true); }
    public void setLowDelay(boolean v) { sp.edit().putBoolean("low_delay", v).apply(); }

    /** Same volume on all channels, see Leveler. */
    public boolean evenVolume() { return sp.getBoolean("even_volume", true); }
    public void setEvenVolume(boolean v) { sp.edit().putBoolean("even_volume", v).apply(); }

    /** TV refresh rate follows the picture (50 Hz for Swedish TV, 24 Hz for film). */
    public boolean matchFrameRate() { return sp.getBoolean("match_fps", true); }
    public void setMatchFrameRate(boolean v) { sp.edit().putBoolean("match_fps", v).apply(); }

    /** The user's own key for opensubtitles.com, "" = none. */
    public String subtitleKey() { return sp.getString("opensubs_key", ""); }
    public void setSubtitleKey(String key) { sp.edit().putString("opensubs_key", key == null ? "" : key.trim()).apply(); }

    /** "" until the user has chosen one. */
    public String language() { return sp.getString("lang", ""); }
    /** Written at once: the app restarts after it. */
    public void setLanguage(String code) { sp.edit().putString("lang", code).commit(); }

    public Net.Config proxy() {
        Net.Config p = new Net.Config();
        p.type = sp.getString("proxy_type", "");
        p.host = sp.getString("proxy_host", "");
        p.port = sp.getInt("proxy_port", 0);
        p.user = sp.getString("proxy_user", "");
        p.pass = sp.getString("proxy_pass", "");
        return p;
    }
    public void setProxy(Net.Config p) {
        sp.edit().putString("proxy_type", p.type).putString("proxy_host", p.host).putInt("proxy_port", p.port)
                .putString("proxy_user", p.user).putString("proxy_pass", p.pass).apply();
        Net.use(p);
    }

    /** Subtitle look: size, colour and background, each an index into SubtitleLook; -1 = as the TV is set. */
    public int subtitleLook(String part) { return sp.getInt("sub_" + part, -1); }
    public void setSubtitleLook(String part, int i) { sp.edit().putInt("sub_" + part, i).apply(); }

    public boolean autoplayNext() { return sp.getBoolean("autoplay", true); }
    public void setAutoplayNext(boolean v) { sp.edit().putBoolean("autoplay", v).apply(); }

    /** Marked intros and credits are skipped without asking. */
    public boolean autoIntro() { return sp.getBoolean("auto_intro", false); }
    public void setAutoIntro(boolean v) { sp.edit().putBoolean("auto_intro", v).apply(); }
    public boolean autoCredits() { return sp.getBoolean("auto_credits", false); }
    public void setAutoCredits(boolean v) { sp.edit().putBoolean("auto_credits", v).apply(); }

    /** Playback buffer choices (index saved in prefs): max buffered time, label and wanted heap bytes. */
    public static final int[] BUFFER_MS = {15_000, 30_000, 60_000, 120_000, 300_000, 600_000};
    public static final String[] BUFFER_LABELS = {"15 s", "30 s", "1 min", "2 min", "5 min", "10 min"};
    private static final int[] BUFFER_MB = {32, 64, 96, 96, 96, 96};

    /** 0..5, default 2 (1 min). Always clamped to the table above. */
    public int bufferIndex() {
        return Math.max(0, Math.min(BUFFER_MS.length - 1, sp.getInt("buffer", 2)));
    }

    public int bufferMs() { return BUFFER_MS[bufferIndex()]; }

    /** Byte ceiling for the player's RAM buffer: min(wanted, heap/3, 96 MB), never below 24 MB. The disk cache takes the rest. */
    public int bufferTargetBytes() {
        long wanted = BUFFER_MB[bufferIndex()] * 1024L * 1024L;
        long cap = Math.min(Runtime.getRuntime().maxMemory() / 3, com.npiptv.app.App.smallMemory ? 48L * 1024 * 1024 : Long.MAX_VALUE);
        long bytes = Math.max(24L * 1024 * 1024, Math.min(Math.min(wanted, cap), 96L * 1024 * 1024));
        return (int) bytes;
    }
    public void setBufferIndex(int i) { sp.edit().putInt("buffer", i).apply(); }

    /** Disk cache for video (lets long films buffer beyond RAM). Applies at next app start. */
    public static final int[] DISK_CACHE_MB = {512, 1024, 2048, 4096};
    public static final String[] DISK_CACHE_LABELS = {"512 MB", "1 GB", "2 GB", "4 GB"};

    /** 0..3, default 0 (512 MB): many TVs have only a few GB for all apps. */
    public int diskCacheIndex() {
        return Math.max(0, Math.min(DISK_CACHE_MB.length - 1, sp.getInt("diskcache", 0)));
    }
    public void setDiskCacheIndex(int i) { sp.edit().putInt("diskcache", i).apply(); }
    public long diskCacheBytes() { return DISK_CACHE_MB[diskCacheIndex()] * 1024L * 1024L; }

    public boolean parentalEnabled() { return sp.getBoolean("parental", false); }
    public void setParentalEnabled(boolean v) { sp.edit().putBoolean("parental", v).apply(); hiddenVersion++; }

    public String pinHash() { return sp.getString("pin", ""); }
    public void setPin(String pin) {
        sp.edit().putString("pin", sha256(pin)).apply();
    }
    public boolean checkPin(String pin) {
        String h = pinHash();
        return !h.isEmpty() && h.equals(sha256(pin));
    }

    public String lastChannel() { return sp.getString(own("last_channel"), ""); }
    public void setLastChannel(String id) { sp.edit().putString(own("last_channel"), id).apply(); }

    public static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    /* ---------------- channel test (kanaltest) ---------------- */

    private String healthPrefix() {
        if (healthPrefixCache == null) healthPrefixCache = prefixOf(active());
        return healthPrefixCache;
    }

    private static String prefixOf(Models.Profile p) {
        String raw = p == null ? "none"
                : (p.kind + "|" + p.server + "|" + p.user + "|" + p.m3uUrl);
        return "health_" + sha256(raw).substring(0, 12);
    }

    /** Key of something that belongs to one source: channel and film ids mean nothing in another. */
    private String own(String key) { return key + "_" + healthPrefix(); }

    /** Favourites and history were shared by all sources before 2.5.0: every source gets a copy. */
    private void splitPerSource() {
        if (sp.getBoolean("per_source", false)) return;
        SharedPreferences.Editor ed = sp.edit().putBoolean("per_source", true);
        for (Models.Profile p : profiles()) {
            String to = "_" + prefixOf(p);
            for (String k : new String[]{"favorites", "progress", "recent", "last_channel"}) {
                if (sp.contains(k + to)) continue;
                if (k.equals("favorites")) {
                    Set<String> v = sp.getStringSet(k, null);
                    if (v != null) ed.putStringSet(k + to, new HashSet<>(v));
                } else {
                    String v = sp.getString(k, null);
                    if (v != null) ed.putString(k + to, v);
                }
            }
        }
        ed.apply();
    }

    /** New address or login for the same source: everything saved for it follows along. */
    private void moveSource(String from, String to) {
        if (from.equals(to)) return;
        SharedPreferences.Editor ed = sp.edit();
        for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            String k = e.getKey();
            if (!k.contains(from) || k.startsWith("last_good_host_") || k.startsWith("bad_hosts_")
                    || k.startsWith("fallback_ok_")) continue;
            String n = k.replace(from, to);
            Object v = e.getValue();
            if (sp.contains(n)) continue;
            if (v instanceof String) ed.putString(n, (String) v);
            else if (v instanceof Integer) ed.putInt(n, (Integer) v);
            else if (v instanceof Long) ed.putLong(n, (Long) v);
            else if (v instanceof Boolean) ed.putBoolean(n, (Boolean) v);
            else if (v instanceof Set) {
                Set<String> copy = new HashSet<>();
                for (Object o : (Set<?>) v) copy.add(String.valueOf(o));
                ed.putStringSet(n, copy);
            }
        }
        ed.apply();
        if (!healthTextFile(to).exists()) healthTextFile(from).renameTo(healthTextFile(to));
    }

    /** Once per playlist: ids that held the place in the list are replaced where they are saved. */
    void moveChannelIds(Models.Profile p, java.util.Map<String, String> ids) {
        String pre = prefixOf(p), done = "stable_ids_" + pre;
        if (ids.isEmpty() || sp.getBoolean(done, false)) return;
        SharedPreferences.Editor ed = sp.edit().putBoolean(done, true);
        try {
            Set<String> favs = new HashSet<>();
            for (String k : sp.getStringSet("favorites_" + pre, new HashSet<String>())) {
                String id = k.startsWith("live:") ? ids.get(k.substring(5)) : null;
                favs.add(id == null ? k : "live:" + id);
            }
            ed.putStringSet("favorites_" + pre, favs);
            String last = ids.get(sp.getString("last_channel_" + pre, ""));
            if (last != null) ed.putString("last_channel_" + pre, last);
            JSONArray recent = new JSONArray(sp.getString("recent_" + pre, "[]"));
            for (int i = 0; i < recent.length(); i++) {
                String id = ids.get(recent.getJSONObject(i).optString("id"));
                if (id != null) recent.getJSONObject(i).put("id", id);
            }
            ed.putString("recent_" + pre, recent.toString());
            JSONObject old = new JSONObject(sp.getString("hidden_live_" + pre, "{}")), hidden = new JSONObject();
            for (Iterator<String> it = old.keys(); it.hasNext(); ) {
                String k = it.next(), id = ids.get(k);
                hidden.put(id == null ? k : id, old.get(k));
            }
            ed.putString("hidden_live_" + pre, hidden.toString());
            JSONObject linked = new JSONObject(sp.getString("match_channels_" + pre, "{}"));
            for (Iterator<String> it = linked.keys(); it.hasNext(); ) {
                JSONObject one = linked.optJSONObject(it.next());
                String id = one == null ? null : ids.get(one.optString("id"));
                if (id != null) one.put("id", id);
            }
            ed.putString("match_channels_" + pre, linked.toString());
        } catch (Exception e) {
            com.npiptv.app.App.logError("kanal-id", e);
            return;
        }
        ed.apply();
        hiddenCache.clear();
        hiddenVersion++;
        manualVersion++;
    }

    public String healthAccount() { return healthPrefix(); }

    private volatile int seenVersion;

    /** Changes when a played channel turned out to have another picture than its name says. */
    public int seenVersion() { return seenVersion; }

    /** Picture height the channels of this source really sent, per channel id. */
    /** Seconds a channel was behind the match when the viewer measured it, 0 = not measured the last two weeks. */
    public int matchDelay(String channelId) {
        try {
            JSONObject one = new JSONObject(sp.getString(own("match_delays"), "{}")).optJSONObject(channelId);
            return one == null || System.currentTimeMillis() - one.optLong("at") > 14 * 86_400_000L ? 0 : one.optInt("s");
        } catch (org.json.JSONException e) { return 0; }
    }

    public void setMatchDelay(String channelId, int seconds) {
        try {
            JSONObject o = new JSONObject(sp.getString(own("match_delays"), "{}"));
            o.put(channelId, new JSONObject().put("s", seconds).put("at", System.currentTimeMillis()));
            sp.edit().putString(own("match_delays"), o.toString()).apply();
        } catch (org.json.JSONException ignored) {}
    }

    public synchronized java.util.Map<String, Integer> seenHeights() {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        try {
            JSONObject o = new JSONObject(sp.getString(own("seen_heights"), "{}"));
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String id = it.next();
                JSONObject one = o.optJSONObject(id);
                if (one != null && MatchResolver.stillTrue(one.optLong("at"), System.currentTimeMillis())) out.put(id, one.optInt("h"));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public synchronized void setSeenHeight(String id, String name, int height) {
        java.util.Map<String, Integer> fresh = seenHeights();
        Integer old = fresh.get(id);
        try {
            JSONObject o = new JSONObject(sp.getString(own("seen_heights"), "{}")), kept = new JSONObject();
            for (String other : fresh.keySet()) kept.put(other, o.get(other));   // the old ones are dropped here
            kept.put(id, new JSONObject().put("h", height).put("at", System.currentTimeMillis()));
            sp.edit().putString(own("seen_heights"), kept.toString()).apply();
        } catch (org.json.JSONException e) { return; }
        if (MatchResolver.quality(name, old == null ? 0 : old) != MatchResolver.quality(name, height)) seenVersion++;
    }

    private java.io.File healthFile(String prefix) {
        return new java.io.File(filesDir, prefix + ".json");
    }

    /** Compact result file (one line per channel id). */
    public java.io.File healthTextFile(String prefix) {
        return new java.io.File(filesDir, prefix + ".txt");
    }

    /** Old JSON result file: only read for the one-time migration. */
    public String healthJson(String prefix) {
        try {
            java.io.File f = healthFile(prefix);
            if (!f.exists()) return "{}";
            byte[] data = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                int off = 0, n;
                while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
            return new String(data, "UTF-8");
        } catch (Exception e) {
            return "{}";
        }
    }

    public void deleteHealthJson(String prefix) {
        try { healthFile(prefix).delete(); } catch (Exception ignored) {}
    }

    public int healthCursor() { return sp.getInt(healthPrefix() + "_cursor", 0); }
    public int healthTotal() { return sp.getInt(healthPrefix() + "_total", 0); }
    public long healthUpdated() { return sp.getLong(healthPrefix() + "_updated", 0); }

    public void setHealthProgress(int cursor, int total) {
        setHealthProgress(healthPrefix(), cursor, total);
    }

    public void setHealthProgress(String prefix, int cursor, int total) {
        sp.edit().putInt(prefix + "_cursor", Math.max(0, cursor))
                .putInt(prefix + "_total", Math.max(0, total))
                .putLong(prefix + "_updated", System.currentTimeMillis())
                .apply();
    }

    public void clearHealth() {
        String prefix = healthPrefix();
        try { healthFile(prefix).delete(); } catch (Exception ignored) {}
        try { healthTextFile(prefix).delete(); } catch (Exception ignored) {}
        sp.edit().remove(prefix)
                .remove(prefix + "_cursor")
                .remove(prefix + "_total")
                .remove(prefix + "_updated").apply();
    }

    public int healthTimeout() { return sp.getInt("health_timeout", 8); }
    public void setHealthTimeout(int v) { sp.edit().putInt("health_timeout", v).apply(); }

    /** Channel test: only ask the server, without starting the stream. */
    public boolean healthPing() { return sp.getBoolean("health_ping", false); }
    public void setHealthPing(boolean v) { sp.edit().putBoolean("health_ping", v).apply(); }

    public int healthConcurrency() { return sp.getInt("health_concurrency", 8); }
    public void setHealthConcurrency(int v) { sp.edit().putInt("health_concurrency", v).apply(); }

    /** 0 = no cap */
    public int healthMaxRun() { return sp.getInt("health_maxrun", 1000); }
    public void setHealthMaxRun(int v) { sp.edit().putInt("health_maxrun", v).apply(); }

    /* ---------------- backup ---------------- */

    private static final String BACKUP_APP = "np-iptv-android";

    /** Caches and per-device state are rebuilt; the PIN never leaves the device and is never overwritten. */
    private static boolean inBackup(String key) {
        if (isHealthKey(key) || key.equals("pin") || key.equals("parental") || key.equals("lang")) return false;
        for (String p : new String[]{"cache_", "catalog_", "update_notes", "bad_hosts_",
                "failed_origin_", "last_good_host_", "fallback_ok_"}) {
            if (key.startsWith(p)) return false;
        }
        return true;
    }

    /** Sources (with passwords), favourites, hidden items, resume points and settings as JSON. */
    public String exportBackup() throws org.json.JSONException {
        JSONObject data = new JSONObject();
        for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            Object v = e.getValue();
            if (v == null || !inBackup(e.getKey())) continue;
            // The type is stored too: SharedPreferences throws when an int is read as a long.
            String type = v instanceof String ? "s" : v instanceof Integer ? "i" : v instanceof Long ? "l"
                    : v instanceof Boolean ? "b" : v instanceof Set ? "set" : null;
            if (type == null) continue;
            data.put(e.getKey(), new JSONObject().put(type, v instanceof Set ? new JSONArray((Set<?>) v) : v));
        }
        return new JSONObject().put("app", BACKUP_APP).put("format", 1)
                .put("created", System.currentTimeMillis()).put("data", data).toString();
    }

    /** Replaces everything {@link #exportBackup} covers. Nothing is changed when the file is not valid. */
    public void importBackup(String json) throws Exception {
        JSONObject data;
        SharedPreferences.Editor ed = sp.edit();
        java.util.Map<String, ?> now = sp.getAll();
        for (String k : now.keySet()) if (inBackup(k)) ed.remove(k);
        try {
            JSONObject o = new JSONObject(json);
            if (!BACKUP_APP.equals(o.optString("app"))) throw new IllegalArgumentException();
            data = o.getJSONObject("data");
            new JSONArray(data.getJSONObject("profiles").getString("s"));
            Iterator<String> it = data.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!inBackup(k)) continue;
                JSONObject v = data.getJSONObject(k);
                Object old = now.get(k), val;
                if (v.has("s")) { val = v.getString("s"); ed.putString(k, (String) val); }
                else if (v.has("i")) { val = v.getInt("i"); ed.putInt(k, (Integer) val); }
                else if (v.has("l")) { val = v.getLong("l"); ed.putLong(k, (Long) val); }
                else if (v.has("b")) { val = v.getBoolean("b"); ed.putBoolean(k, (Boolean) val); }
                else {
                    JSONArray a = v.getJSONArray("set");
                    Set<String> set = new HashSet<>();
                    for (int i = 0; i < a.length(); i++) set.add(a.getString(i));
                    val = set;
                    ed.putStringSet(k, set);
                }
                if (old != null && !(old instanceof Set ? val instanceof Set : old.getClass() == val.getClass())) {
                    throw new IllegalArgumentException();
                }
            }
        } catch (Exception e) {
            throw new Exception(Lang.t("The file is not a backup from NP IPTV for Android."));
        }
        if (!ed.commit()) throw new Exception(Lang.t("Could not save. Is the storage full?"));
        splitPerSource();   // the copy may be from before 2.5.0
        Net.use(proxy());
        healthPrefixCache = null;
        hiddenCache.clear();
        hiddenVersion++;
        manualVersion++;
        settingsVersion.incrementAndGet();
    }

    public void clearAllData() {
        final List<Models.Profile> gone = profiles();
        new Thread(new Runnable() {
            @Override public void run() { for (Models.Profile p : gone) XtreamSource.purgeStorage(p); }
        }, "np-purge").start();
        healthPrefixCache = null;
        hiddenCache.clear();
        hiddenVersion++;
        sp.edit().clear().apply();
        Net.use(proxy());
        settingsVersion.incrementAndGet();   // clear() does not notify listeners before API 30
    }
}
