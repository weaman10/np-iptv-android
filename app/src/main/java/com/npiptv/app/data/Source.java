package com.npiptv.app.data;

import java.util.List;

/** Contract every playlist backend implements. */
public interface Source {
    Models.Profile profile();

    /**
     * Warms the local catalogue ("live" | "movies" | "series") in the background
     * so opening the section is instant. Must be safe to call from a worker.
     */
    default void prefetch(String kind) {}

    /** Full details for one movie (cast, backdrop, plot…) or null if unsupported. */
    default Models.Movie movieInfo(String id) throws Exception { return null; }

    /** Full details for one series or null if unsupported. */
    default Models.Series seriesInfo(String id) throws Exception { return null; }

    /** Items already stored for this profile (0 when unknown). */
    default int liveCount() { return 0; }

    default int movieCount() { return 0; }

    default int seriesCount() { return 0; }

    String kind();

    List<Models.Category> liveCategories() throws Exception;

    List<Models.Channel> live(String categoryId) throws Exception;

    /** Load one category only when the backend supports it (used by Sport guide). */
    default List<Models.Channel> liveForCategory(String categoryId) throws Exception {
        return live(categoryId);
    }

    default List<Models.Channel> livePage(String categoryId, int limit, int offset) throws Exception {
        List<Models.Channel> all = live(categoryId);
        if (limit <= 0 || offset >= all.size()) return new java.util.ArrayList<>();
        return new java.util.ArrayList<>(all.subList(offset, Math.min(all.size(), offset + limit)));
    }

    /** Page of channels limited to any of the given categories (null = all). */
    default List<Models.Channel> livePageIn(List<String> categories, int limit, int offset)
            throws Exception {
        return livePageIn(categories, null, limit, offset);
    }

    /**
     * Page of channels in any of {@code categories} (null = all) and in none of
     * {@code excluded} (null = nothing excluded). Fallback filters in memory.
     */
    default List<Models.Channel> livePageIn(List<String> categories, List<String> excluded,
                                            int limit, int offset) throws Exception {
        boolean noExclude = excluded == null || excluded.isEmpty();
        if (noExclude && (categories == null || categories.isEmpty())) {
            return livePage("", limit, offset);
        }
        if (noExclude && categories.size() == 1) return livePage(categories.get(0), limit, offset);
        java.util.Set<String> wanted = categories == null || categories.isEmpty() ? null
                : new java.util.HashSet<>(categories);
        java.util.Set<String> skipCats = noExclude ? null : new java.util.HashSet<>(excluded);
        List<Models.Channel> out = new java.util.ArrayList<>();
        int skip = offset;
        for (Models.Channel ch : live("")) {
            if (wanted != null && !wanted.contains(ch.group)) continue;
            if (skipCats != null && skipCats.contains(ch.group)) continue;
            if (skip > 0) { skip--; continue; }
            out.add(ch);
            if (limit > 0 && out.size() >= limit) break;
        }
        return out;
    }

    /**
     * Next/previous channel (wrapping) relative to {@code channelId}, optionally within
     * one category. Used by the player to zap without loading the whole list.
     */
    default Models.Channel liveNeighbor(String categoryId, String channelId, int direction)
            throws Exception {
        List<Models.Channel> all = live(categoryId == null ? "" : categoryId);
        for (int i = 0; i < all.size(); i++) {
            if (channelId != null && channelId.equals(all.get(i).id)) {
                return all.size() < 2 ? null
                        : all.get((i + (direction >= 0 ? 1 : -1) + all.size()) % all.size());
            }
        }
        return null;
    }

    /**
     * Progress of a catalogue search. Called from the searching (background) thread in
     * batches with (rows examined, rows of the profile); the receiver must hop to the UI
     * thread itself. {@link #cancelled()} lets a stale search stop between batches.
     */
    interface SearchProgress {
        void onProgress(int done, int total);
        default boolean cancelled() { return false; }
        /**
         * The catalogue of this kind is not imported yet: the search returned what
         * exists (usually nothing) instead of waiting, and an import runs elsewhere.
         */
        default void onCatalogLoading() {}
    }

    /** True while a catalogue import/load of {@code kind} runs in the background. */
    default boolean catalogLoading(String kind) { return false; }

    /**
     * Last import problem of {@code kind}: null = none, "" = imported but empty,
     * otherwise the error message.
     */
    default String catalogError(String kind) { return null; }

    /** Receives (stream id, category id) for each channel during {@link #scanLive}. */
    interface ChannelVisitor {
        void visit(String id, String category);
    }

    /**
     * Keyset page: the next {@code limit} channels after the row {@code afterRowid}
     * (0 = from the start); every returned channel has {@code row} set so the caller
     * can pass the last one's row back. Sources without a database use the row as a
     * list position (this default), which behaves the same for the caller.
     */
    default List<Models.Channel> livePageAfter(List<String> categories, List<String> excluded,
                                               long afterRowid, int limit) throws Exception {
        List<Models.Channel> out = livePageIn(categories, excluded, limit, (int) afterRowid);
        for (int i = 0; i < out.size(); i++) out.get(i).row = afterRowid + i + 1;
        return out;
    }

    default List<Models.Movie> moviesPageAfter(List<String> categories, long afterRowid,
                                               int limit) throws Exception {
        List<Models.Movie> out = moviesPageIn(categories, limit, (int) afterRowid);
        for (int i = 0; i < out.size(); i++) out.get(i).row = afterRowid + i + 1;
        return out;
    }

    default List<Models.Series> seriesPageAfter(List<String> categories, long afterRowid,
                                                int limit) throws Exception {
        List<Models.Series> out = seriesPageIn(categories, limit, (int) afterRowid);
        for (int i = 0; i < out.size(); i++) out.get(i).row = afterRowid + i + 1;
        return out;
    }

    /** Page in {@link VodFilter} order, limited to {@code categories} (null = all). */
    default List<Models.Movie> moviesSorted(List<String> categories, int sort, int limit, int offset)
            throws Exception {
        List<Models.Movie> all = new java.util.ArrayList<>();
        for (Models.Movie x : movies("")) if (categories == null || categories.contains(x.group)) all.add(x);
        VodFilter.sortMovies(all, sort);
        return new java.util.ArrayList<>(all.subList(Math.min(offset, all.size()), Math.min(all.size(), offset + limit)));
    }

    /** Page in {@link VodFilter} order, limited to {@code categories} (null = all). */
    default List<Models.Series> seriesSorted(List<String> categories, int sort, int limit, int offset)
            throws Exception {
        List<Models.Series> all = new java.util.ArrayList<>();
        for (Models.Series x : seriesList("")) if (categories == null || categories.contains(x.group)) all.add(x);
        VodFilter.sortSeries(all, sort);
        return new java.util.ArrayList<>(all.subList(Math.min(offset, all.size()), Math.min(all.size(), offset + limit)));
    }

    /** Streams the account may run at once; 0 when unknown. Worker thread. */
    default int maxConnections() throws Exception { return 0; }

    interface EachChannel { void visit(Models.Channel ch); }

    /** Walks every channel without keeping them in memory. */
    default void eachLive(EachChannel visitor) throws Exception {
        for (Models.Channel ch : live("")) visitor.visit(ch);
    }

    /** Walks the channels of some groups only. */
    default void eachLive(List<String> categories, EachChannel visitor) throws Exception {
        java.util.Set<String> in = new java.util.HashSet<>(categories);
        eachLive(ch -> { if (in.contains(ch.group)) visitor.visit(ch); });
    }

    /** Walks every channel's id and category without keeping them in memory. */
    default void scanLive(ChannelVisitor visitor) throws Exception {
        for (Models.Channel ch : live("")) visitor.visit(ch.id, ch.group);
    }

    default List<Models.Movie> moviesPage(String categoryId, int limit, int offset) throws Exception {
        List<Models.Movie> all = movies(categoryId);
        if (limit <= 0 || offset >= all.size()) return new java.util.ArrayList<>();
        return new java.util.ArrayList<>(all.subList(offset, Math.min(all.size(), offset + limit)));
    }

    /** Page of movies limited to any of the given categories (null = all). */
    default List<Models.Movie> moviesPageIn(List<String> categories, int limit, int offset)
            throws Exception {
        if (categories == null || categories.isEmpty()) return moviesPage("", limit, offset);
        if (categories.size() == 1) return moviesPage(categories.get(0), limit, offset);
        List<Models.Movie> out = new java.util.ArrayList<>();
        int skip = offset;
        for (String id : categories) {
            List<Models.Movie> part = moviesPage(id, 0, 0);
            if (skip > 0) {
                if (skip >= part.size()) { skip -= part.size(); continue; }
                part = part.subList(skip, part.size());
                skip = 0;
            }
            for (Models.Movie m : part) {
                out.add(m);
                if (limit > 0 && out.size() >= limit) return out;
            }
        }
        return out;
    }

    /** Page of series limited to any of the given categories (null = all). */
    default List<Models.Series> seriesPageIn(List<String> categories, int limit, int offset)
            throws Exception {
        if (categories == null || categories.isEmpty()) return seriesPage("", limit, offset);
        if (categories.size() == 1) return seriesPage(categories.get(0), limit, offset);
        List<Models.Series> out = new java.util.ArrayList<>();
        int skip = offset;
        for (String id : categories) {
            List<Models.Series> part = seriesPage(id, 0, 0);
            if (skip > 0) {
                if (skip >= part.size()) { skip -= part.size(); continue; }
                part = part.subList(skip, part.size());
                skip = 0;
            }
            for (Models.Series one : part) {
                out.add(one);
                if (limit > 0 && out.size() >= limit) return out;
            }
        }
        return out;
    }

    default List<Models.Series> seriesPage(String categoryId, int limit, int offset) throws Exception {
        List<Models.Series> all = seriesList(categoryId);
        if (limit <= 0 || offset >= all.size()) return new java.util.ArrayList<>();
        return new java.util.ArrayList<>(all.subList(offset, Math.min(all.size(), offset + limit)));
    }

    /** Puts a channel next to another one for good, see {@link CatalogDb#moveLive}. False = not possible right now. Worker thread. */
    default boolean moveLive(Store.Move move) throws Exception { return false; }

    /** Channels with the given ids, in the order of {@code ids}. In-memory fallback (M3U). */
    default List<Models.Channel> liveByIds(List<String> ids) throws Exception {
        java.util.Map<String, Models.Channel> byId = new java.util.HashMap<>();
        for (Models.Channel ch : live("")) byId.put(ch.id, ch);
        List<Models.Channel> out = new java.util.ArrayList<>();
        for (String id : ids) { Models.Channel ch = byId.get(id); if (ch != null) out.add(ch); }
        return out;
    }

    default List<Models.Movie> moviesByIds(List<String> ids) throws Exception {
        java.util.Map<String, Models.Movie> byId = new java.util.HashMap<>();
        for (Models.Movie m : movies("")) byId.put(m.id, m);
        List<Models.Movie> out = new java.util.ArrayList<>();
        for (String id : ids) { Models.Movie m = byId.get(id); if (m != null) out.add(m); }
        return out;
    }

    default List<Models.Series> seriesByIds(List<String> ids) throws Exception {
        java.util.Map<String, Models.Series> byId = new java.util.HashMap<>();
        for (Models.Series s : seriesList("")) byId.put(s.id, s);
        List<Models.Series> out = new java.util.ArrayList<>();
        for (String id : ids) { Models.Series s = byId.get(id); if (s != null) out.add(s); }
        return out;
    }

    /** One channel by id, so a manual match link never depends on what is in memory. */
    default Models.Channel channelById(String id) throws Exception {
        if (id == null || id.isEmpty()) return null;
        for (Models.Channel ch : live("")) {
            if (id.equals(ch.id)) return ch;
        }
        return null;
    }

    /**
     * Search by name: all words of {@code q}, any order, best match first. {@code cats} null =
     * every category; {@code p} null = no progress, and an empty catalogue is imported first.
     */
    default List<Models.Channel> searchLive(String q, int limit) throws Exception {
        return searchLive(q, limit, null, null);
    }

    default List<Models.Channel> searchLive(String q, int limit, java.util.Collection<String> cats,
                                       SearchProgress p) throws Exception {
        List<Models.Channel> out = new java.util.ArrayList<>();
        String needle = Util.norm(q);
        for (Models.Channel x : live("")) {
            if (out.size() >= limit) break;
            if (cats != null && !cats.contains(x.group)) continue;
            if (Util.hasWords(Util.normUncached(x.name), needle)) out.add(x);
        }
        return out;
    }

    default List<Models.Movie> searchMovies(String q, int limit) throws Exception {
        return searchMovies(q, limit, null, null);
    }

    default List<Models.Movie> searchMovies(String q, int limit, java.util.Collection<String> cats,
                                       SearchProgress p) throws Exception {
        List<Models.Movie> out = new java.util.ArrayList<>();
        String needle = Util.norm(q);
        for (Models.Movie x : movies("")) {
            if (out.size() >= limit) break;
            if (cats != null && !cats.contains(x.group)) continue;
            if (Util.hasWords(Util.normUncached(x.name), needle)) out.add(x);
        }
        return out;
    }

    default List<Models.Series> searchSeries(String q, int limit) throws Exception {
        return searchSeries(q, limit, null, null);
    }

    default List<Models.Series> searchSeries(String q, int limit, java.util.Collection<String> cats,
                                       SearchProgress p) throws Exception {
        List<Models.Series> out = new java.util.ArrayList<>();
        String needle = Util.norm(q);
        for (Models.Series x : seriesList("")) {
            if (out.size() >= limit) break;
            if (cats != null && !cats.contains(x.group)) continue;
            if (Util.hasWords(Util.normUncached(x.name), needle)) out.add(x);
        }
        return out;
    }

    List<Models.Category> movieCategories() throws Exception;

    List<Models.Movie> movies(String categoryId) throws Exception;

    List<Models.Category> seriesCategories() throws Exception;

    List<Models.Series> seriesList(String categoryId) throws Exception;

    List<Models.Season> seasons(String seriesId) throws Exception;

    List<Models.Program> shortEpg(String streamId, int limit) throws Exception;

    String liveUrl(Models.Channel ch);

    String liveUrlAlt(Models.Channel ch);

    String movieUrl(Models.Movie movie);

    String episodeUrl(Models.Episode ep);

    /** Applies Tidy to the stored list again; true when it changed. Worker thread. */
    default boolean tidy() throws Exception { return false; }

    /** {cleaned names, duplicates, dead, headings} or null. */
    default int[] tidyStats() { return null; }

    /** What can be watched afterwards on a channel, oldest first; the last one may still be on. */
    default List<Models.Program> archive(String channelId) throws Exception { return new java.util.ArrayList<>(); }

    /** Worker thread only: may have to ask the server what time it is there. */
    String archiveUrl(String channelId, long start, int minutes);

    String archiveUrlAlt(String channelId, long start, int minutes);

    String epgUrl();

    /** One line about a host for the settings page: does it answer, and does it know the account? */
    String testHost(String host);

    void clearCache();
}
