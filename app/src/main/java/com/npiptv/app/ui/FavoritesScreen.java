package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;

import java.util.ArrayList;
import java.util.List;

/** Browse everything marked as a favorite. */
public class FavoritesScreen implements Screen {
    private final Context c;
    private final LinearLayout root;
    private final RecyclerView list;
    private final TextView status;
    private final TextView chipAll, chipLive, chipMovies, chipSeries;

    private final List<Models.Channel> channels = new ArrayList<>();
    private final List<Models.Movie> movies = new ArrayList<>();
    private final List<Models.Series> series = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();

    private Adapter adapter;
    private String filter = "all";
    private boolean loaded, first = true;
    private int loadToken;
    /** Favourite ids the catalogue did not know, per type: not looked up again each time. */
    private final java.util.Set<String> unresolvedLive = new java.util.HashSet<>();
    private final java.util.Set<String> unresolvedMovies = new java.util.HashSet<>();
    private final java.util.Set<String> unresolvedSeries = new java.util.HashSet<>();
    private String unresolvedFor = "";

    private static class Row {
        String type;
        String title;
        String sub;
        String logo;
        Object ref;
    }

    public FavoritesScreen(Context c) {
        this.c = c;
        root = Ui.col(c);
        root.setBackgroundColor(Ui.BG);

        LinearLayout head = Ui.row(c, 14);
        Ui.pad(head, 28, 22, 28, 10);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.icon(c, R.drawable.ic_star, 20, Ui.accent(c)));
        head.addView(Ui.text(c, Lang.t("Favourites"), 26, Ui.TEXT, true));
        status = Ui.text(c, "", 12, Ui.DIM, false);
        head.addView(status);
        root.addView(head);

        LinearLayout chips = Ui.row(c, 8);
        Ui.pad(chips, 28, 4, 28, 10);
        chipAll = chip(Lang.t("All"), "all");
        chipLive = chip(Lang.t("Live TV"), "live");
        chipMovies = chip(Lang.t("Movies"), "movies");
        chipSeries = chip(Lang.t("Series"), "series");
        chips.addView(chipAll);
        chips.addView(chipLive);
        chips.addView(chipMovies);
        chips.addView(chipSeries);
        root.addView(chips);

        list = new RecyclerView(c);
        list.setLayoutManager(Ui.list(c));
        Busy.placeholders(list, status);
        list.setHasFixedSize(true);
        list.setClipToPadding(false);
        list.setPadding(Ui.dp(c, 28), Ui.dp(c, 4), Ui.dp(c, 28), Ui.dp(c, 24));
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        selectChip("all");
    }

    private TextView chip(String label, final String id) {
        TextView t = Ui.text(c, label, 13, Ui.DIM, true);
        t.setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 8));
        t.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1));
        Ui.focusable(t);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                selectChip(id);
                rebuild();
            }
        });
        return t;
    }

    private void selectChip(String id) {
        filter = id;
        chipAll.setBackground(bgFor("all".equals(id)));
        chipLive.setBackground(bgFor("live".equals(id)));
        chipMovies.setBackground(bgFor("movies".equals(id)));
        chipSeries.setBackground(bgFor("series".equals(id)));
        chipAll.setTextColor("all".equals(id) ? Ui.TEXT : Ui.DIM);
        chipLive.setTextColor("live".equals(id) ? Ui.TEXT : Ui.DIM);
        chipMovies.setTextColor("movies".equals(id) ? Ui.TEXT : Ui.DIM);
        chipSeries.setTextColor("series".equals(id) ? Ui.TEXT : Ui.DIM);
    }

    private TextView selectedChip() {
        return "live".equals(filter) ? chipLive : "movies".equals(filter) ? chipMovies
                : "series".equals(filter) ? chipSeries : chipAll;
    }

    private android.graphics.drawable.Drawable bgFor(boolean on) {
        return on ? Ui.ringBg(c, Ui.alpha(Ui.accent(c), 0x33), Ui.CARD_FOCUS, 9, Ui.accent(c))
                : Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1);
    }

    @Override public View view() { return root; }

    @Override public void onResume() {
        if (first) { first = false; loadLibrary(); return; }
        // Only favourites added elsewhere since last time are fetched; removed ones
        // just drop out in rebuild(). Nothing else is read from the catalogue.
        loadLibrary();
    }

    @Override public boolean onBack() { return false; }

    /** Result of one background fetch: only the favourites not cached yet. */
    private static final class Fetched {
        java.util.Set<String> adult;
        final List<Models.Channel> channels = new ArrayList<>();
        final List<Models.Movie> movies = new ArrayList<>();
        final List<Models.Series> series = new ArrayList<>();
        boolean liveOk, moviesOk, seriesOk;
    }

    private static java.util.Set<String> idsOfChannels(List<Models.Channel> l) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Models.Channel x : l) out.add(x.id);
        return out;
    }
    private static java.util.Set<String> idsOfMovies(List<Models.Movie> l) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Models.Movie x : l) out.add(x.id);
        return out;
    }
    private static java.util.Set<String> idsOfSeries(List<Models.Series> l) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (Models.Series x : l) out.add(x.id);
        return out;
    }

    private static List<String> missing(java.util.Set<String> wanted, java.util.Set<String> have,
                                        java.util.Set<String> unresolved) {
        List<String> out = new ArrayList<>();
        for (String id : wanted) if (!have.contains(id) && !unresolved.contains(id)) out.add(id);
        java.util.Collections.sort(out);
        return out;
    }

    /** "live:12"-style keys of groups parental control hides; empty while it is off. */
    private java.util.Set<String> adult = new java.util.HashSet<>();

    private boolean adultChecked;

    private static java.util.Set<String> adultGroups(Source s) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try { for (Models.Category x : s.liveCategories()) if (Util.isAdult(x.name)) out.add("live:" + x.id); } catch (Exception ignored) {}
        try { for (Models.Category x : s.movieCategories()) if (Util.isAdult(x.name)) out.add("vod:" + x.id); } catch (Exception ignored) {}
        try { for (Models.Category x : s.seriesCategories()) if (Util.isAdult(x.name)) out.add("series:" + x.id); } catch (Exception ignored) {}
        return out;
    }

    private void loadLibrary() {
        final Source s = App.get().source;
        if (s == null) { status.setText(Lang.t("No account")); return; }
        // Only the ids of favourites that are not in the per-type caches yet.
        final List<String> needLive, needMovies, needSeries;
        try {
            // A different source/account has a different catalogue: forget what was missing.
            String srcKey = s.profile() == null ? "" : com.npiptv.app.data.XtreamSource.cacheKeyFor(s.profile());
            if (!srcKey.equals(unresolvedFor)) {
                unresolvedFor = srcKey;
                unresolvedLive.clear(); unresolvedMovies.clear(); unresolvedSeries.clear();
                channels.clear(); movies.clear(); series.clear();
                adult.clear();
                adultChecked = false;
            }
            needLive = missing(App.get().store.favoriteIds("live"), idsOfChannels(channels), unresolvedLive);
            needMovies = missing(App.get().store.favoriteIds("vod"), idsOfMovies(movies), unresolvedMovies);
            needSeries = missing(App.get().store.favoriteIds("series"), idsOfSeries(series), unresolvedSeries);
        } catch (Exception ex) { rebuild(); return; }
        boolean needAdult = App.get().store.parentalEnabled() && adult.isEmpty() && !adultChecked;
        if (needAdult) adultChecked = true;
        if (!needAdult && needLive.isEmpty() && needMovies.isEmpty() && needSeries.isEmpty()) {
            loaded = true;
            rebuild();
            return;
        }
        final int token = ++loadToken;
        if (!loaded) status.setText(Lang.t("Loading favourites…"));
        App.get().bg(new App.Job<Fetched>() {
            @Override public Fetched run() {
                Fetched f = new Fetched();
                if (App.get().store.parentalEnabled()) f.adult = adultGroups(s);
                // Only a successful lookup may mark ids as unresolved; an error retries later.
                try {
                    if (!needLive.isEmpty()) {
                        f.channels.addAll(s.liveByIds(needLive));
                        f.liveOk = true;
                    }
                } catch (Exception ignored) {}
                try {
                    if (!needMovies.isEmpty()) {
                        f.movies.addAll(s.moviesByIds(needMovies));
                        f.moviesOk = true;
                    }
                } catch (Exception ignored) {}
                try {
                    if (!needSeries.isEmpty()) {
                        f.series.addAll(s.seriesByIds(needSeries));
                        f.seriesOk = true;
                    }
                } catch (Exception ignored) {}
                return f;
            }
        }, new App.Done<Fetched>() {
            @Override public void done(Fetched f, Exception e) {
                if (token != loadToken) return;
                if (f != null) {
                    if (f.adult != null) adult = f.adult;
                    if (f.liveOk) {
                        java.util.Set<String> got = idsOfChannels(f.channels);
                        for (String id : needLive) if (!got.contains(id)) unresolvedLive.add(id);
                    }
                    if (f.moviesOk) {
                        java.util.Set<String> got = idsOfMovies(f.movies);
                        for (String id : needMovies) if (!got.contains(id)) unresolvedMovies.add(id);
                    }
                    if (f.seriesOk) {
                        java.util.Set<String> got = idsOfSeries(f.series);
                        for (String id : needSeries) if (!got.contains(id)) unresolvedSeries.add(id);
                    }
                    channels.addAll(f.channels);
                    movies.addAll(f.movies);
                    series.addAll(f.series);
                    sortByName();
                }
                loaded = true;
                rebuild();
            }
        });
    }

    /** The favourites arrive in id order; show them by name, and the channels in the order the viewer gave them. */
    private void sortByName() {
        java.util.Collections.sort(channels, new java.util.Comparator<Models.Channel>() {
            @Override public int compare(Models.Channel a, Models.Channel b) {
                return String.CASE_INSENSITIVE_ORDER.compare(
                        a.name == null ? "" : a.name, b.name == null ? "" : b.name);
            }
        });
        final java.util.Map<String, Integer> place = new java.util.HashMap<>();
        for (String id : App.get().store.favoriteOrder()) place.put(id, place.size());
        // Stable: favourites added since the last move come last, by name.
        java.util.Collections.sort(channels, new java.util.Comparator<Models.Channel>() {
            @Override public int compare(Models.Channel a, Models.Channel b) { return Integer.compare(at(a), at(b)); }
            private int at(Models.Channel ch) { Integer i = place.get(ch.id); return i == null ? Integer.MAX_VALUE : i; }
        });
        java.util.Collections.sort(movies, new java.util.Comparator<Models.Movie>() {
            @Override public int compare(Models.Movie a, Models.Movie b) {
                return String.CASE_INSENSITIVE_ORDER.compare(
                        a.name == null ? "" : a.name, b.name == null ? "" : b.name);
            }
        });
        java.util.Collections.sort(series, new java.util.Comparator<Models.Series>() {
            @Override public int compare(Models.Series a, Models.Series b) {
                return String.CASE_INSENSITIVE_ORDER.compare(
                        a.name == null ? "" : a.name, b.name == null ? "" : b.name);
            }
        });
    }

    private static String keyOf(Row r) {
        Object ref = r.ref;
        String id = ref instanceof Models.Channel ? ((Models.Channel) ref).id
                : ref instanceof Models.Movie ? ((Models.Movie) ref).id
                : ref instanceof Models.Series ? ((Models.Series) ref).id : "";
        return r.type + ":" + id;
    }

    private void startMove(Row r) {
        int live = 0;
        for (Row x : rows) if ("live".equals(x.type)) live++;   // they come first, also under "All"
        final int count = live;
        MoveMode.start((android.app.Activity) c, list, rows.indexOf(r), r.title, new MoveMode.Host() {
            @Override public int size() { return count; }
            @Override public void move(int from, int to) {
                rows.add(to, rows.remove(from));
                adapter.notifyItemMoved(from, to);
            }
            @Override public void save(int from, int to) {
                // Placed by its neighbour, so favourites that are not shown (hidden groups) keep their places.
                Object moved = rows.get(to).ref, next = rows.get(to > 0 ? to - 1 : 1).ref;
                channels.remove(moved);
                channels.add(channels.indexOf(next) + (to > 0 ? 1 : 0), (Models.Channel) moved);
                List<String> ids = new ArrayList<>();
                for (Models.Channel ch : channels) ids.add(ch.id);
                App.get().store.setFavoriteOrder(ids);
            }
        });
    }

    private void rebuild() {
        MoveMode.stop();
        // Which row (and whether its ★) had focus before the list changes.
        int focusPos = -1;
        boolean focusStar = false;
        String focusKey = null;
        if (list.hasFocus()) {
            View fc = list.getFocusedChild();
            RecyclerView.ViewHolder vh = fc == null ? null : list.findContainingViewHolder(fc);
            if (vh instanceof Adapter.H) {
                focusPos = vh.getBindingAdapterPosition();
                focusStar = ((Adapter.H) vh).star.isFocused();
                if (focusPos >= 0 && focusPos < rows.size()) focusKey = keyOf(rows.get(focusPos));
            }
        }
        rows.clear();
        java.util.Set<String> favs;
        try { favs = App.get().store.favoriteKeys(); } catch (Exception ex) { favs = new java.util.HashSet<>(); }
        // Cached objects whose favourite flag is gone are dropped here, locally.
        pruneUnfavorited(favs);

        java.util.Set<String> hiddenLive = App.get().store.hidden("live").keySet();
        java.util.Set<String> hiddenMovies = App.get().store.hidden("movie").keySet();
        java.util.Set<String> hiddenSeries = App.get().store.hidden("series").keySet();
        java.util.Set<String> hiddenCats = App.get().store.hidden("cat").keySet();
        boolean parental = App.get().store.parentalEnabled();
        if ("all".equals(filter) || "live".equals(filter)) {
            java.util.Map<String, String> own = App.get().store.ownNumbers();
            for (Models.Channel ch : channels) {
                String num = own.containsKey(ch.id) ? own.get(ch.id) : ch.num;
                if (hiddenLive.contains(ch.id)) continue;
                if (hiddenCats.contains(ch.group) || parental && adult.contains("live:" + ch.group)) continue;
                if (!favs.contains("live:" + ch.id)) continue;
                Row r = new Row();
                r.type = "live";
                r.title = ch.name;
                r.sub = Lang.t("Live TV") + (num == null || num.isEmpty() ? "" : Lang.t("  ·  Channel ") + num);
                r.logo = ch.logo;
                r.ref = ch;
                rows.add(r);
            }
        }
        if ("all".equals(filter) || "movies".equals(filter)) {
            for (Models.Movie m : movies) {
                if (hiddenMovies.contains(m.id)) continue;
                if (hiddenCats.contains(m.group) || parental && adult.contains("vod:" + m.group)) continue;
                if (!favs.contains("vod:" + m.id)) continue;
                Row r = new Row();
                r.type = "movies";
                r.title = m.name;
                r.sub = Lang.t("Movie") + (m.rating == null || m.rating.isEmpty() ? "" : "  ·  ★ " + m.rating);
                r.logo = m.poster;
                r.ref = m;
                rows.add(r);
            }
        }
        if ("all".equals(filter) || "series".equals(filter)) {
            for (Models.Series s : series) {
                if (hiddenSeries.contains(s.id)) continue;
                if (hiddenCats.contains(s.group) || parental && adult.contains("series:" + s.group)) continue;
                if (!favs.contains("series:" + s.id)) continue;
                Row r = new Row();
                r.type = "series";
                r.title = s.name;
                r.sub = Lang.t("Series##one") + (s.rating == null || s.rating.isEmpty() ? "" : "  ·  ★ " + s.rating);
                r.logo = s.poster;
                r.ref = s;
                rows.add(r);
            }
        }

        // Where focus should land: the same row if it is still there, otherwise the
        // row that took the removed one's place (or the new last row).
        int target = -1;
        if (focusPos >= 0) {
            if (focusKey != null) {
                for (int i = 0; i < rows.size(); i++) {
                    if (focusKey.equals(keyOf(rows.get(i)))) { target = i; break; }
                }
            }
            if (target < 0 && !rows.isEmpty()) target = Math.min(focusPos, rows.size() - 1);
            if (rows.isEmpty()) {
                // Nothing left in the list: keep focus on this screen (the active chip),
                // before the last row is removed and Android picks nav "Hem".
                selectedChip().requestFocus();
            } else if (focusPos >= rows.size()) {
                // The focused row is about to be dropped; move to a row that stays.
                View v = list.getLayoutManager().findViewByPosition(target);
                if (v != null) v.requestFocus();
            }
        }

        if (adapter == null) {
            adapter = new Adapter();
            list.setAdapter(adapter);
            list.addItemDecoration(new Space(0, 3));
        } else adapter.notifyDataSetChanged();

        status.setText(!loaded ? Lang.t("Loading favourites…")
                : (rows.isEmpty() ? Lang.t("No favourites yet") : rows.size() + (rows.size() == 1 ? Lang.t(" favourite") : Lang.n(rows.size(), " favourites"))));
        if (target >= 0) {
            final int pos = target;
            final boolean star = focusStar;
            list.scrollToPosition(pos);
            list.post(new Runnable() {
                @Override public void run() {
                    View v = list.getLayoutManager().findViewByPosition(pos);
                    if (v == null) return;
                    RecyclerView.ViewHolder vh = list.getChildViewHolder(v);
                    View want = star && vh instanceof Adapter.H ? ((Adapter.H) vh).star : v;
                    if (!want.isFocused()) want.requestFocus();
                }
            });
        } else if (focusPos < 0 && !rows.isEmpty()) {
            list.post(new Runnable() {
                @Override public void run() {
                    // Only from the menu row that opened this page: never away from the tabs.
                    View f = root.getRootView().findFocus();
                    View v = list.getLayoutManager().findViewByPosition(0);
                    if (v != null && (f == null || f.isSelected())) v.requestFocus();
                }
            });
        }
    }

    private void pruneUnfavorited(java.util.Set<String> favs) {
        for (java.util.Iterator<Models.Channel> it = channels.iterator(); it.hasNext();)
            if (!favs.contains("live:" + it.next().id)) it.remove();
        for (java.util.Iterator<Models.Movie> it = movies.iterator(); it.hasNext();)
            if (!favs.contains("vod:" + it.next().id)) it.remove();
        for (java.util.Iterator<Models.Series> it = series.iterator(); it.hasNext();)
            if (!favs.contains("series:" + it.next().id)) it.remove();
    }

    private void remove(Row r) {
        try {
            if ("live".equals(r.type)) {
                Models.Channel ch = (Models.Channel) r.ref;
                App.get().store.toggleFavorite("live", ch.id);
            } else if ("movies".equals(r.type)) {
                Models.Movie m = (Models.Movie) r.ref;
                App.get().store.toggleFavorite("vod", m.id);
            } else {
                Models.Series s = (Models.Series) r.ref;
                App.get().store.toggleFavorite("series", s.id);
            }
        } catch (Exception ignored) {}
        rebuild();
    }

    private void showActions(final Row r) {
        if (!"live".equals(r.type)) { open(r); return; }
        ChannelMenu.show(c, (Models.Channel) r.ref, new Runnable() {
            @Override public void run() {
                rebuild();
                if (rows.isEmpty()) Ui.focusFirst(root);
            }
        }, null, App.get().store.favoriteCount("live") < 2 ? null : new Runnable() {
            @Override public void run() { startMove(r); }
        });
    }

    private void open(Row r) {
        if ("live".equals(r.type)) {
            Openers.playChannel(c, (Models.Channel) r.ref, "favorites");
        } else if ("movies".equals(r.type)) {
            Openers.playMovie(c, (Models.Movie) r.ref);
        } else {
            Openers.playSeries(c, (Models.Series) r.ref, new Openers.Status() {
                @Override public void set(String text) { status.setText(text); }
            });
        }
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.H> {
        class H extends RecyclerView.ViewHolder {
            final LinearLayout box;
            final LogoView logo;
            final TextView title, sub, kind, star;
            H(LinearLayout v) {
                super(v);
                box = v;
                logo = (LogoView) v.getChildAt(0);
                LinearLayout col = (LinearLayout) v.getChildAt(1);
                title = (TextView) col.getChildAt(0);
                sub = (TextView) col.getChildAt(1);
                kind = (TextView) v.getChildAt(2);
                star = (TextView) v.getChildAt(3);
            }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout row = Ui.row(c, 14);
            Ui.pad(row, 12, 8, 12, 8);
            row.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 10, Ui.LINE, 1));
            LogoView logo = new LogoView(c, 76, 46, 8);
            row.addView(logo, new LinearLayout.LayoutParams(Ui.dp(c, 76), Ui.dp(c, 46)));
            LinearLayout col = Ui.col(c);
            TextView title = Ui.text(c, "", 15, Ui.TEXT, true);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = Ui.text(c, "", 11, Ui.DIM, false);
            sub.setSingleLine(true);
            col.addView(title);
            col.addView(sub);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView kind = Ui.text(c, "", 10, Ui.accent(c), true);
            kind.setPadding(0, 0, Ui.dp(c, 8), 0);
            row.addView(kind);
            TextView star = Ui.text(c, "★", 18, Ui.WARN, true);
            star.setPadding(Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 6));
            Ui.focusable(star);
            row.addView(star);
            Ui.focusable(row);
            final H holder = new H(row);
            // Listeners once per holder; the row is looked up by position.
            holder.star.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int pos = holder.getBindingAdapterPosition();
                    if (pos >= 0 && pos < rows.size()) remove(rows.get(pos));
                }
            });
            Ui.press(holder.box, new Runnable() {
                @Override public void run() {
                    int pos = holder.getBindingAdapterPosition();
                    if (pos >= 0 && pos < rows.size()) open(rows.get(pos));
                }
            }, new Runnable() {
                @Override public void run() {
                    int pos = holder.getBindingAdapterPosition();
                    if (pos >= 0 && pos < rows.size()) showActions(rows.get(pos));
                }
            });
            return holder;
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Row r = rows.get(position);
            holder.title.setText(r.title);
            holder.sub.setText(r.sub);
            holder.logo.setImage(r.logo, r.title);
            holder.kind.setText("live".equals(r.type) ? Lang.t("LIVE TV") : ("movies".equals(r.type) ? Lang.t("MOVIE") : Lang.t("SERIES")));
        }

        @Override public int getItemCount() { return rows.size(); }
    }
}
