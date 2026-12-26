package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Start page: continue watching, recent channels and shortcuts. */
public class HomeScreen implements Screen {
    public interface Listener { void open(String id); }

    private final Context c;
    private final Listener listener;
    private final ScrollView scroll;
    private final LinearLayout body;

    public HomeScreen(Context c, Listener l) {
        this.c = c;
        this.listener = l;

        scroll = new ScrollView(c);
        scroll.setFocusable(false);   // the cards take the focus, never the page itself
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Ui.BG);
        body = Ui.col(c);
        Ui.pad(body, Ui.isNarrow(c) ? 20 : 44, Ui.isNarrow(c) ? 16 : 32,
                Ui.isNarrow(c) ? 20 : 44, 32);
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    @Override public View view() { return scroll; }

    /** Everything the page shows, as one cheap string; rebuilt only when it changes. */
    private String builtSignature;

    /**
     * Continue-watching rows shown in this build, with their logo views, so a
     * missing poster can be filled in from the catalogue after the page is up.
     * Old progress rows were saved without a poster; the catalogue lookup fixes
     * those without a network call (the DB is indexed on id / name).
     */
    private final List<Models.Progress> cardProgress = new java.util.ArrayList<>();
    private final List<LogoView> cardLogos = new java.util.ArrayList<>();
    private int posterToken;
    /**
     * (profile|key) -> poster. Survives rebuilds and is read from the UI thread
     * while a worker fills it, hence a concurrent map. The profile is part of the
     * key: "vod:123" means different titles on two providers.
     */
    private static final java.util.Map<String, String> POSTER_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();


    @Override public void onResume() {
        String sig = signature();
        if (sig.equals(builtSignature) && body.getChildCount() > 0) return;
        builtSignature = sig;
        rebuild();
    }

    /**
     * settingsVersion moves on every preference write that is not health bookkeeping:
     * profile, theme/accent, favourites, recent channels and watch progress all live
     * there. Added: the day (header date), layout width, source type and the "now"
     * lines of the shown recent channels (they follow the EPG).
     */
    private String signature() {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append(App.get().store.settingsVersion());
            sb.append('|').append(new SimpleDateFormat("yyyyDDD", Locale.ROOT).format(new Date()));
            sb.append('|').append(Ui.isNarrow(c)).append(Ui.isCompact(c));
            Source src = App.get().source;
            sb.append('|').append(src == null ? 0 : System.identityHashCode(src));
            com.npiptv.app.data.Epg epg = App.get().epg;
            sb.append('|').append(epg != null && epg.isLoaded());
            List<Models.Channel> recent = App.get().store.recent();
            for (int i = 0; i < recent.size() && i < 4; i++) {
                sb.append('|').append(nowLabel(recent.get(i)));
            }
        } catch (Exception e) {
            // Unknown state: never reuse the old page.
            sb.append('|').append(System.nanoTime());
        }
        return sb.toString();
    }

    @Override public boolean onBack() { return false; }

    /** Rebuilds the page and puts focus back on the same card (by tag) if it had focus. */
    private void rebuild() {
        View focused = body.findFocus();
        Object focusTag = focused == null ? null : focusKey(focused);
        boolean hadFocus = focused != null;
        buildPage();
        if (hadFocus) {
            View target = focusTag == null ? null : body.findViewWithTag(focusTag);
            if (target == null || !target.requestFocus()) Ui.focusFirst(body);
        }
    }

    /** Nearest tagged view at or above {@code v} inside the page. */
    private Object focusKey(View v) {
        while (v != null && v != body) {
            if (v.getTag() instanceof String) return v.getTag();
            android.view.ViewParent p = v.getParent();
            v = p instanceof View ? (View) p : null;
        }
        return null;
    }

    private void buildPage() {
        body.removeAllViews();
        cardProgress.clear();
        cardLogos.clear();
        Models.Profile p = null;
        try { p = App.get().store.active(); } catch (Exception ignored) {}

        LinearLayout head = Ui.row(c, 12);
        LinearLayout titles = Ui.col(c);
        TextView kicker = Ui.text(c, "NP IPTV", 10, Ui.accent(c), true);
        kicker.setLetterSpacing(0.16f);
        titles.addView(kicker);
        titles.addView(Ui.text(c, Lang.t("Home"), 30, Ui.TEXT, true));
        String date = new SimpleDateFormat("EEEE d MMMM", Lang.locale()).format(new Date());
        titles.addView(Ui.text(c, date + (p == null ? "" : "  ·  " + p.name), 12, Ui.DIM, false));
        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView search = Ui.icon(c, R.drawable.ic_search, 16, Ui.TEXT);
        search.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8));
        search.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 99, 0, 0));
        Ui.focusable(search);
        search.setTag("head:search");
        search.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { listener.open("search"); }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                Ui.dp(c, 36), Ui.dp(c, 36));
        slp.leftMargin = Ui.dp(c, 10);
        head.addView(search, slp);

        ImageView gear = Ui.icon(c, R.drawable.ic_settings, 16, Ui.TEXT);
        gear.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8));
        gear.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 99, 0, 0));
        Ui.focusable(gear);
        gear.setTag("head:settings");
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { listener.open("settings"); }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                Ui.dp(c, 36), Ui.dp(c, 36));
        glp.leftMargin = Ui.dp(c, 10);
        head.addView(gear, glp);
        body.addView(head);

        if (p == null) {
            body.addView(Ui.text(c, Lang.t("No account is selected. Open Settings to add one."),
                    16, Ui.DIM, false));
            return;
        }

        List<Models.Progress> progress = App.get().store.progressList();
        List<Models.Channel> recent = App.get().store.recent();

        // The hero is the welcome/single-item banner. When there is progress to
        // resume, the card row itself is the section, so the same title is not
        // shown twice (which looked like a duplicate entry).
        if (progress.isEmpty()) body.addView(hero(recent));

        LinearLayout columns = Ui.row(c, 20);
        LinearLayout left = Ui.col(c);
        LinearLayout right = Ui.col(c);

        left.addView(sectionHeader(Lang.t("Continue watching"), progress.isEmpty() ? null : progress.size() + Lang.t(" in progress")));
        if (progress.isEmpty()) {
            left.addView(emptyNote(Lang.t("Nothing in progress. Start a movie or an episode.")));
        } else {
            LinearLayout row = Ui.row(c, 0);
            int cardWidth = Ui.isCompact(c) ? 236 : 268;
            int shown = Math.min(8, progress.size());
            for (int i = 0; i < shown; i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        Ui.dp(c, cardWidth), ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) lp.leftMargin = Ui.dp(c, 10);
                row.addView(continueCard(progress.get(i)), lp);
            }
            left.addView(hscroll(row));
        }

        left.addView(sectionHeader(Lang.t("Recent channels"), recent.isEmpty() ? null : Lang.t("Pick up where you were")));
        if (recent.isEmpty()) {
            left.addView(emptyNote(Lang.t("Your recently watched channels appear here.")));
        } else {
            int shown = Math.min(4, recent.size());
            for (int i = 0; i < shown; i++) {
                left.addView(recentRow(recent.get(i)));
            }
        }

        right.addView(sectionHeader(Lang.t("Shortcuts"), null));
        right.addView(quickGrid());

        right.addView(sectionHeader(Lang.t("Overview"), null));
        LinearLayout overview = Ui.col(c);
        overview.setBackground(Ui.shape(Ui.BG_SOFT, 14, c, Ui.LINE, 1));
        Ui.pad(overview, 16, 12, 16, 12);
        int favs = 0;
        try { favs = App.get().store.favoriteCount("live") + App.get().store.favoriteCount("vod")
                + App.get().store.favoriteCount("series"); } catch (Exception ignored) {}
        overview.addView(infoLine(Lang.t("Favourites"), String.valueOf(favs)));
        overview.addView(infoLine(Lang.t("Continue watching"), String.valueOf(progress.size())));
        overview.addView(infoLine(Lang.t("Recent channels"), String.valueOf(recent.size())));
        String kind = "M3U";
        try { kind = App.get().source != null && "xtream".equals(App.get().source.kind())
                ? "Xtream Codes" : "M3U"; } catch (Exception ignored) {}
        overview.addView(infoLine(Lang.t("Account"), kind));
        right.addView(overview);

        if (Ui.isNarrow(c)) {
            columns.setOrientation(LinearLayout.VERTICAL);
            columns.addView(left, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = Ui.dp(c, 4);
            columns.addView(right, rlp);
        } else {
            columns.addView(left, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            columns.addView(right, new LinearLayout.LayoutParams(
                    Ui.dp(c, Ui.isCompact(c) ? 268 : 300), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        body.addView(columns);

        // Old resume rows were saved without a poster: fill them in from the
        // catalogue in the background (no network, no UI stall).
        resolvePosters();
    }

    private View sectionHeader(String title, String sub) {
        LinearLayout row = Ui.row(c, 10);
        row.setGravity(Gravity.BOTTOM);
        row.addView(Ui.text(c, title, 18, Ui.TEXT, true));
        if (sub != null) {
            TextView count = Ui.text(c, sub, 10, Ui.DIM, false);
            count.setPadding(0, 0, 0, Ui.dp(c, 3));
            row.addView(count);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(c, 20);
        lp.bottomMargin = Ui.dp(c, 8);
        row.setLayoutParams(lp);
        return row;
    }

    private View infoLine(String label, String value) {
        LinearLayout row = Ui.row(c, 8);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(Ui.text(c, label, 12, Ui.DIM, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Ui.text(c, value, 13, Ui.TEXT, true));
        row.setPadding(0, Ui.dp(c, 3), 0, Ui.dp(c, 3));
        return row;
    }

    private View quickGrid() {
        LinearLayout grid = Ui.col(c);
        String[][] items = {
                {Lang.t("Live TV"), "live", String.valueOf(R.drawable.ic_live)},
                {Lang.t("Movies"), "movies", String.valueOf(R.drawable.ic_movie)},
                {Lang.t("Series"), "series", String.valueOf(R.drawable.ic_series)},
                {Lang.t("Sports guide"), "guide", String.valueOf(R.drawable.ic_guide)},
                {Lang.t("Favourites"), "favorites", String.valueOf(R.drawable.ic_star)},
                {Lang.t("Channel test"), "health", String.valueOf(R.drawable.ic_health)},
                {Lang.t("Search"), "search", String.valueOf(R.drawable.ic_search)},
                {Lang.t("Settings"), "settings", String.valueOf(R.drawable.ic_settings)}
        };
        for (int r = 0; r < 4; r++) {
            LinearLayout row = Ui.row(c, 8);
            for (int col = 0; col < 2; col++) {
                int i = r * 2 + col;
                TextView tile = Ui.text(c, items[i][0], 12, Ui.TEXT, true);
                tile.setGravity(Gravity.CENTER_VERTICAL);
                tile.setSingleLine(true);
                tile.setCompoundDrawablesWithIntrinsicBounds(Integer.parseInt(items[i][2]), 0, 0, 0);
                int sz = Ui.dp(c, 14);
                android.graphics.drawable.Drawable d = tile.getCompoundDrawables()[0];
                if (d != null) {
                    d.setBounds(0, 0, sz, sz);
                    d.setTint(Ui.accent(c));
                    tile.setCompoundDrawables(d, null, null, null);
                }
                tile.setCompoundDrawablePadding(Ui.dp(c, 7));
                tile.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 8), 0);
                tile.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 10, Ui.LINE, 1));
                Ui.focusable(tile);
                Ui.focusScale(tile);
                final String target = items[i][1];
                tile.setTag("quick:" + target);
                tile.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { listener.open(target); }
                });
                row.addView(tile, new LinearLayout.LayoutParams(
                        0, Ui.dp(c, 52), 1));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r > 0) lp.topMargin = Ui.dp(c, 8);
            grid.addView(row, lp);
        }
        return grid;
    }

    private View recentRow(final Models.Channel ch) {
        LinearLayout row = Ui.row(c, 10);
        row.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 10, Ui.LINE, 1));
        Ui.pad(row, 10, 7, 12, 7);
        LogoView logo = new LogoView(c, 54, 34, 7);
        logo.setImage(ch.logo, ch.name);
        row.addView(logo, new LinearLayout.LayoutParams(
                Ui.dp(c, 54), Ui.dp(c, 34)));
        LinearLayout col = Ui.col(c);
        TextView name = Ui.text(c, ch.name, 13, Ui.TEXT, true);
        name.setSingleLine(true);
        TextView now = Ui.text(c, nowLabel(ch), 10, Ui.DIM, false);
        now.setSingleLine(true);
        col.addView(name);
        col.addView(now);
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView play = Ui.text(c, "▶", 12, Ui.accent(c), true);
        play.setPadding(Ui.dp(c, 8), 0, 0, 0);
        row.addView(play);
        Ui.focusable(row);
        Ui.focusScale(row);
        row.setTag("recent:" + ch.id);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playChannel(ch); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(c, 6);
        row.setLayoutParams(lp);
        return row;
    }

    private String nowLabel(Models.Channel ch) {
        try {
            com.npiptv.app.data.Epg epg = App.get().epg;
            if (epg != null && epg.isLoaded()) {
                com.npiptv.app.data.Models.Program now = epg.now(ch);
                if (now != null) return Util.hm(now.start) + "  " + now.title;
            }
        } catch (Exception ignored) {}
        return Lang.t("Live TV");
    }

    private View hero(List<Models.Channel> recent) {
        FrameLayout panel = new FrameLayout(c);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Ui.CARD, Ui.BG_SOFT});
        g.setCornerRadius(Ui.dp(c, 18));
        g.setStroke(Ui.dp(c, 1), Ui.alpha(Ui.accent(c), 0x88));
        panel.setBackground(g);
        boolean narrow = Ui.isNarrow(c);
        Ui.pad(panel, narrow ? 16 : 28, narrow ? 14 : 24, narrow ? 16 : 28, narrow ? 14 : 24);

        LinearLayout row = Ui.row(c, narrow ? 14 : 24);
        panel.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int logoSize = narrow ? 96 : 150;
        LogoView logo = new LogoView(c, logoSize, logoSize, 14);
        row.addView(logo, new LinearLayout.LayoutParams(Ui.dp(c, logoSize), Ui.dp(c, logoSize)));

        LinearLayout text = Ui.col(c);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (!recent.isEmpty()) {
            Models.Channel ch = recent.get(0);
            text.addView(kicker(Lang.t("LAST CHANNEL")));
            text.addView(Ui.text(c, ch.name, narrow ? 21 : 30, Ui.TEXT, true));
            text.addView(Ui.text(c, Lang.t("Continue watching the channel"), 15, Ui.DIM, false));
            logo.setImage(ch.logo, ch.name);
            TextView play = Dialogs.button(c, Lang.t("Play"), true);
            play.setTag("hero:play");
            play.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { playChannel(ch); }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    narrow ? Ui.dp(c, 120) : Ui.dp(c, 150), narrow ? Ui.dp(c, 40) : Ui.dp(c, 46));
            plp.topMargin = Ui.dp(c, 18);
            text.addView(play, plp);
        } else {
            logo.setImage("", "NP IPTV");
            text.addView(kicker(Lang.t("WELCOME")));
            text.addView(Ui.text(c, "NP IPTV", narrow ? 25 : 34, Ui.TEXT, true));
            text.addView(Ui.text(c, Lang.t("All your content in one place – live TV, movies, series and a sports guide."),
                    15, Ui.DIM, false));
            LinearLayout actions = Ui.row(c, 10);
            TextView live = Dialogs.button(c, Lang.t("Open Live TV"), true);
            live.setTag("hero:live");
            live.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { listener.open("live"); }
            });
            actions.addView(live);
            TextView guide = Dialogs.button(c, Lang.t("Open the sports guide"), false);
            guide.setTag("hero:guide");
            guide.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { listener.open("guide"); }
            });
            actions.addView(guide);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = Ui.dp(c, 18);
            text.addView(actions, alp);
        }
        return panel;
    }
    private View hscroll(View content) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setFocusable(false);   // no ring of its own: the remote would vanish here
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(content, new android.widget.HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return hs;
    }

    private View emptyNote(String text) {
        TextView t = Ui.text(c, text, 14, Ui.DIM, false);
        t.setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6));
        return t;
    }

    private View kicker(String text) {
        TextView t = Ui.text(c, text, 11, Ui.accent(c), true);
        t.setLetterSpacing(0.16f);
        t.setPadding(0, 0, 0, Ui.dp(c, 6));
        return t;
    }

    private ProgressBar bar(int value) {
        ProgressBar b = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        b.setMax(1000);
        b.setProgress(value);
        b.setProgressTintList(ColorStateList.valueOf(Ui.accent(c)));
        b.setProgressBackgroundTintList(ColorStateList.valueOf(0x33FFFFFF));
        return b;
    }

    /**
     * Compact resume card: a small poster on the left and the facts on the
     * right. It used to be a 238 dp card with a 134 dp block on top, which read
     * as a big empty box next to the narrow "Snabbval" tiles - especially when
     * the provider sent no poster, so only the initials were visible.
     */
    private View continueCard(final Models.Progress p) {
        LinearLayout card = Ui.row(c, 10);
        card.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 12, Ui.LINE, 1));
        Ui.pad(card, 8, 8, 10, 8);
        Ui.focusable(card);
        Ui.focusScale(card);

        LogoView logo = new LogoView(c, 64, 84, 8);
        card.addView(logo, new LinearLayout.LayoutParams(Ui.dp(c, 64), Ui.dp(c, 84)));
        String poster = p.logo == null ? "" : p.logo.trim();
        if (poster.isEmpty() && p.key != null) {
            String cached = POSTER_CACHE.get(posterKey(p));
            if (cached != null) poster = cached;
        }
        logo.setImage(poster, p.title);
        cardProgress.add(p);
        cardLogos.add(logo);

        LinearLayout col = Ui.col(c);
        col.setGravity(Gravity.CENTER_VERTICAL);

        TextView t = Ui.text(c, p.title, 14, Ui.TEXT, true);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(t);

        if (p.subtitle != null && !p.subtitle.isEmpty()) {
            TextView s = Ui.text(c, p.subtitle, 11, Ui.DIM, false);
            s.setSingleLine(true);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setPadding(0, Ui.dp(c, 2), 0, 0);
            col.addView(s);
        }

        ProgressBar b = bar(p.duration > 0 ? (int) (p.position * 1000 / p.duration) : 0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 3));
        blp.topMargin = Ui.dp(c, 7);
        col.addView(b, blp);

        if (p.duration > 0) {
            long left = Math.max(0, p.duration - p.position);
            TextView r = Ui.text(c, Util.fmtDuration(left) + Lang.t(" left"), 10, Ui.accent(c), true);
            r.setPadding(0, Ui.dp(c, 4), 0, 0);
            col.addView(r);
        }

        card.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playProgress(p); }
        });
        return card;
    }

    /**
     * Fills in posters for resume rows that were saved before the player stored
     * one. Runs off the UI thread (catalogue DB lookups only) and drops its
     * result if the page was rebuilt in the meantime.
     */
    private void resolvePosters() {
        final List<Models.Progress> need = new java.util.ArrayList<>();
        for (Models.Progress p : cardProgress) {
            if (p == null || p.key == null) continue;
            if (p.logo != null && !p.logo.trim().isEmpty()) continue;
            if (POSTER_CACHE.containsKey(posterKey(p))) continue;
            if (p.title == null || p.title.trim().isEmpty()) continue;
            need.add(p);
        }
        final Source src = App.get().source;
        if (need.isEmpty() || src == null) return;
        final int token = ++posterToken;
        // Read on the UI thread: a profile switch while the worker runs must not
        // file this account's posters under the next account's prefix.
        final String prefix = posterPrefix();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                java.util.Map<String, String> found = new java.util.HashMap<>();
                List<String> vodIds = new java.util.ArrayList<>();
                List<String> liveIds = new java.util.ArrayList<>();
                List<Models.Progress> seriesNeed = new java.util.ArrayList<>();
                for (Models.Progress p : need) {
                    if ("live".equals(p.type)) liveIds.add(p.id);
                    else if ("series".equals(p.type)) seriesNeed.add(p);
                    else if (p.id != null && !p.id.isEmpty()) vodIds.add(p.id);
                }
                try {
                    if (!vodIds.isEmpty()) {
                        for (Models.Movie m : src.moviesByIds(vodIds)) {
                            if (m.poster != null && !m.poster.trim().isEmpty()) {
                                found.put(prefix + "vod:" + m.id, m.poster);
                            }
                        }
                    }
                } catch (Exception ignored) {}
                try {
                    if (!liveIds.isEmpty()) {
                        for (Models.Channel ch : src.liveByIds(liveIds)) {
                            if (ch.logo != null && !ch.logo.trim().isEmpty()) {
                                found.put(prefix + "live:" + ch.id, ch.logo);
                            }
                        }
                    }
                } catch (Exception ignored) {}
                for (Models.Progress p : seriesNeed) {
                    try {
                        // Episode ids are not series ids: find the series by title.
                        Models.Series hit = bestSeries(src.searchSeries(p.title, 6), p.title);
                        if (hit != null && hit.poster != null && !hit.poster.trim().isEmpty()) {
                            found.put(prefix + p.key, hit.poster);
                        }
                    } catch (Exception ignored) {}
                }
                // No negative caching: on a cold start the catalogue may not be
                // imported yet, and then a miss says nothing about the title.
                POSTER_CACHE.putAll(found);
                scroll.post(new Runnable() {
                    @Override public void run() {
                        if (token != posterToken) return;
                        for (int i = 0; i < cardLogos.size() && i < cardProgress.size(); i++) {
                            Models.Progress p = cardProgress.get(i);
                            if (p == null || p.key == null) continue;
                            String poster = POSTER_CACHE.get(posterKey(p));
                            if (poster != null && !poster.isEmpty()) {
                                cardLogos.get(i).setImage(poster, p.title);
                            }
                        }
                    }
                });
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** Cache key for one resume row, scoped to the active provider/account. */
    private static String posterPrefix() {
        String profile = "";
        try {
            Models.Profile pf = App.get().store.active();
            if (pf != null) profile = pf.kind + "|" + pf.server + "|" + pf.user + "|" + pf.m3uUrl;
        } catch (Exception ignored) {}
        return profile + "#";
    }

    private static String posterKey(Models.Progress p) {
        return posterPrefix() + (p == null || p.key == null ? "" : p.key);
    }

    /** Exact (case/space-insensitive) title match first, otherwise nothing. */
    private static Models.Series bestSeries(List<Models.Series> hits, String title) {
        if (hits == null || hits.isEmpty() || title == null) return null;
        String want = title.trim().toLowerCase(Locale.ROOT);
        for (Models.Series s : hits) {
            if (s.name == null) continue;
            if (s.name.trim().toLowerCase(Locale.ROOT).equals(want)) return s;
        }
        return null;
    }
    private void playChannel(Models.Channel ch) {
        Source s = App.get().source;
        if (s == null) return;
        Players.Item it = new Players.Item();
        it.url = s.liveUrl(ch);
        it.altUrl = s.liveUrlAlt(ch);
        it.title = ch.name;
        it.subtitle = Lang.t("Live broadcast");
        it.logo = ch.logo;
        it.live = true;
        it.epgId = ch.epgId;
        it.categoryId = ch.group;
        it.key = "live:" + ch.id;
        it.type = "live";
        it.id = ch.id;
        it.origin = "home";
        try {
            App.get().store.addRecent(ch);
            App.get().store.setLastChannel(ch.id);
        } catch (Exception ignored) {}
        Players.open(c, it);
    }

    private void playProgress(Models.Progress p) {
        Players.Item it = new Players.Item();
        it.url = p.url;
        // Built from the id: the saved address stops working when the login or server changes.
        Source s = App.get().source;
        if (s != null && !p.id.isEmpty() && "vod".equals(p.type)) {
            Models.Movie m = new Models.Movie();
            m.id = p.id;
            m.ext = Util.extOf(p.url);
            it.url = s.movieUrl(m);
        } else if (s != null && !p.id.isEmpty() && "series".equals(p.type)) {
            Models.Episode ep = new Models.Episode();
            ep.id = p.id;
            ep.ext = Util.extOf(p.url);
            it.url = s.episodeUrl(ep);
        }
        it.title = p.title;
        it.subtitle = p.subtitle;
        it.logo = p.logo;
        it.key = p.key;
        it.type = p.type;
        it.id = p.id;
        it.seriesId = p.seriesId;
        it.ext = p.ext;
        it.startAt = p.position;
        Players.open(c, it);
    }
}
