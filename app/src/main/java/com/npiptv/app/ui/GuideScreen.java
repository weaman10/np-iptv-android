package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.Epg;
import com.npiptv.app.data.Football;
import com.npiptv.app.data.BackupFeed;
import com.npiptv.app.data.FootballFeed;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.data.MatchResolver;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Sport;
import com.npiptv.app.data.Util;
import com.npiptv.app.data.WorldGuide;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** EPG timeline: channel column plus a horizontal program strip per channel. */
public class GuideScreen implements Screen {
    private final Context c;
    private final LinearLayout root;
    private final RecyclerView catList, rows;
    private final TextView status;
    private TextView womenBtn;

    private TextView filterBtn;
    private final List<Models.Category> allCategories = new ArrayList<>();
    private final List<Models.Channel> baseChannels = new ArrayList<>();
    private final List<Models.Channel> channels = new ArrayList<>();
    private final Map<String, String> sportTypes = new HashMap<>();
    private boolean channelsLoaded;
    /** Channel id -> "20:45  Liverpool - Everton", shown on its row. */
    private final Map<String, String> rowMatch = new HashMap<>();
    private final Map<String, FootballFeed.Match> rowFixture = new HashMap<>();

    private RowAdapter rowAdapter;
    private boolean first = true;
    private long windowStart;
    private String lastFilter = "";
    private int lastHidden = -1;
    private int lastManual;
    private String lastResolveKey = "";
    private String sportId = "football";
    private String sportSectionsSeen = "";
    private final List<String> sportIds = new ArrayList<>();
    private SportAdapter sportAdapter;
    private FootballFeed.Feed feed;
    private boolean feedLoading;
    private boolean feedFailed;
    private long feedLastAttempt;
    private final android.os.Handler feedHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final android.os.Handler healthHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private int healthRetries;
    private final Runnable feedTick = new Runnable() {
        @Override public void run() {
            // No polling while the app is in the background.
            if (!App.foreground) {
                feedHandler.postDelayed(this, 2 * 60 * 1000L);
                return;
            }
            windowStart = windowStart();
            ensureFootballFeed();
            ensureEpg();
            if (feed != null && !resolving && !resolveKey(feed).equals(lastResolveKey)) resolveAllMatches();
            refreshTopMatches();
            feedHandler.postDelayed(this, 2 * 60 * 1000L);
        }
    };
    private android.widget.HorizontalScrollView matchScroll;
    private LinearLayout matchStrip;
    private final Map<String, List<MatchResolver.Hit>> matchHits = new HashMap<>();
    private volatile int resolveToken;
    private String resolvingKey = "";
    private boolean resolving;
    /** The buttons at the top. */
    private final LinearLayout head;
    private final TextView countryBtn;
    private int lastCard, lastRow;
    /** Loading before anybody has opened the guide. */
    private boolean warming;
    private Map<String, Integer> seenHeights = new HashMap<>();

    public GuideScreen(Context c) {
        this.c = c;
        windowStart = windowStart();

        root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        head = Ui.row(c, 14);
        Ui.pad(head, 28, 22, 28, 10);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.icon(c, R.drawable.ic_guide, 20, Ui.accent(c)));
        head.addView(Ui.text(c, Lang.t("Sports guide"), 26, Ui.TEXT, true));
        status = Ui.text(c, "", 12, Ui.DIM, false);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ViewGroup bar = FlowRow.beside(head);
        if (bar == head) head.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        filterBtn = Ui.text(c, Lang.t("GROUPS"), 12, Ui.accent(c), true);
        Ui.pad(filterBtn, 12, 8, 12, 8);
        filterBtn.setBackground(Ui.ringBg(c, Ui.CARD, Ui.CARD_FOCUS, 7, Ui.LINE));
        Ui.focusable(filterBtn);
        filterBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseGuideGroups(); }
        });
        bar.addView(filterBtn);
        updateGroupsButton();

        countryBtn = Ui.text(c, "", 12, Ui.accent(c), true);
        Ui.pad(countryBtn, 12, 8, 12, 8);
        countryBtn.setBackground(Ui.ringBg(c, Ui.CARD, Ui.CARD_FOCUS, 7, Ui.LINE));
        Ui.focusable(countryBtn);
        countryBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseCountry(); }
        });
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cblp.leftMargin = Ui.dp(c, 6);
        bar.addView(countryBtn, cblp);
        updateCountryButton();

        TextView sectionsBtn = Ui.text(c, Lang.t("SECTIONS"), 12, Ui.accent(c), true);
        Ui.pad(sectionsBtn, 12, 8, 12, 8);
        sectionsBtn.setBackground(Ui.ringBg(c, Ui.CARD, Ui.CARD_FOCUS, 7, Ui.LINE));
        Ui.focusable(sectionsBtn);
        sectionsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseSections(); }
        });
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.leftMargin = Ui.dp(c, 6);
        bar.addView(sectionsBtn, sblp);

        TextView searchBtn = Ui.text(c, Lang.t("SEARCH"), 12, Ui.accent(c), true);
        Ui.pad(searchBtn, 12, 8, 12, 8);
        searchBtn.setBackground(Ui.ringBg(c, Ui.CARD, Ui.CARD_FOCUS, 7, Ui.LINE));
        Ui.focusable(searchBtn);
        searchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (c instanceof MainActivity) ((MainActivity) c).open("search");
            }
        });
        LinearLayout.LayoutParams srchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srchLp.leftMargin = Ui.dp(c, 6);
        bar.addView(searchBtn, srchLp);

        womenBtn = Ui.text(c, "", 12, Ui.accent(c), true);
        Ui.pad(womenBtn, 12, 8, 12, 8);
        Ui.focusable(womenBtn);
        womenBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                App.get().store.setShowWomenMatches(!App.get().store.showWomenMatches());
                updateWomenButton();
                resolveAllMatches();
                refreshTopMatches();
            }
        });
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.leftMargin = Ui.dp(c, 6);
        bar.addView(womenBtn, wlp);
        if (bar != head) bar.addView(status);
        updateWomenButton();

        root.addView(head);

        matchScroll = new android.widget.HorizontalScrollView(c);
        matchScroll.setFocusable(false);   // no ring of its own: the remote would vanish here
        matchScroll.setHorizontalScrollBarEnabled(false);
        matchScroll.setClipToPadding(false);
        matchScroll.setVisibility(View.GONE);
        matchStrip = Ui.row(c, 10);
        Ui.pad(matchStrip, 28, 2, 28, 8);
        matchScroll.addView(matchStrip);
        root.addView(matchScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 116)));

        catList = new RecyclerView(c);
        catList.setLayoutManager(new LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false));
        catList.setClipToPadding(false);
        catList.setPadding(Ui.dp(c, 28), 0, Ui.dp(c, 28), Ui.dp(c, 6));
        catList.setBackgroundColor(Color.TRANSPARENT);
        root.addView(catList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 48)));
        catList.addItemDecoration(new Space(8, 0));
        sportAdapter = new SportAdapter();
        catList.setAdapter(sportAdapter);
        reloadSportSections();

        rows = new RecyclerView(c);
        rows.setLayoutManager(Ui.list(c));
        Busy.placeholders(rows, status);
        rows.setHasFixedSize(true);
        rows.setClipChildren(false);
        rows.setPadding(Ui.dp(c, 28), Ui.dp(c, 6), Ui.dp(c, 28), Ui.dp(c, 20));
        rows.setClipToPadding(false);
        root.addView(rows, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                warming = false;
                if (feedFailed) feedLastAttempt = 0;   // it may have failed before anybody looked
                feedHandler.removeCallbacks(feedTick);
                feedHandler.post(feedTick);
                // The foreign schedules are fetched in the background; match again when they land.
                WorldGuide.setListener(new Runnable() {
                    @Override public void run() {
                        if (!root.isAttachedToWindow()) return;
                        resolveAllMatches();
                    }
                });
                scheduleHealthRefresh();   // the health ticker stopped when we left
            }
            @Override public void onViewDetachedFromWindow(View v) {
                feedHandler.removeCallbacks(feedTick);
                healthHandler.removeCallbacksAndMessages(null);
                WorldGuide.setListener(null);
            }
        });
    }

    /** Epg retries a failed load by itself (once a minute at most). */
    private void ensureEpg() {
        Epg epg = App.get().epg;
        if (!root.isAttachedToWindow()) return;   // the big schedule can wait until the guide is opened
        if (epg.isLoaded() || epg.url() == null || epg.url().trim().isEmpty() || epgWaiting) return;
        epgWaiting = true;
        epg.load(new Epg.Callback() {
            @Override public void done(int n, String error) {
                App.get().ui(new Runnable() {
                    @Override public void run() {
                        epgWaiting = false;
                        if (!App.get().epg.isLoaded()) return;
                        windowStart = windowStart();
                        if (root.isAttachedToWindow()) resolveAllMatches();
                    }
                });
            }
        });
    }

    private boolean epgWaiting;

    private static long windowStart() {
        long now = System.currentTimeMillis();
        long half = 30 * 60 * 1000L;
        return now - (now % half) - half;
    }

    @Override public View view() { return root; }

    /** Fetches the matches and finds their channels while the user is somewhere else. */
    void warm() {
        warming = true;
        onResume();
    }

    /** On screen, or loading ahead of the first visit. */
    private boolean live() { return warming || root.isAttachedToWindow(); }

    /** The chosen sport, not the buttons in the header. */
    @Override public View start() {
        RecyclerView.ViewHolder h = catList.findViewHolderForAdapterPosition(sportIds.indexOf(sportId));
        return h == null ? root : h.itemView;
    }

    @Override public void onResume() {
        if (first) { first = false; loadCategories(); return; }
        if (reloadSportSections() && channelsLoaded) {
            feed = null;
            ensureFootballFeed();
        }
        int manual = App.get().store.manualVersion();
        if (manual != lastManual) {
            lastManual = manual;
            if (feed != null) {
                try {
                    resolveAllMatches();
                    refreshTopMatches();
                } catch (Throwable ignored) {}
            }
        }
        String filter = App.get().store.categoryFilter();
        int hidden = App.get().store.hiddenVersion();
        if (!filter.equals(lastFilter) || hidden != lastHidden) {
            lastFilter = filter;
            lastHidden = hidden;
            loadCategories();
            return;
        }
        Ui.redrawList(start(), rows, rowAdapter);
        scheduleHealthRefresh();
        windowStart = windowStart();
        // A guide loaded elsewhere, a new day or a changed setting: match again.
        if (feed != null && !resolveKey(feed).equals(lastResolveKey)) resolveAllMatches();
        refreshTopMatches();
    }

    /** From anywhere in the section to the chosen sport; from there the shell opens the menu. */
    @Override public boolean onBack() {
        if (root.isInTouchMode() || !root.hasFocus() || catList.hasFocus()) return false;
        return focusSport();
    }

    /**
     * Four floors: buttons, matches, sports, channels. UP and DOWN always go to the next one.
     * Android's own search picks whatever is closest, which skipped the buttons to the right.
     */
    @Override public boolean onKey(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || !root.hasFocus()) return false;
        int code = e.getKeyCode();
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP, down = code == KeyEvent.KEYCODE_DPAD_DOWN;
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            // Right edge: stay on this floor.
            ViewGroup floor = head.hasFocus() ? head : matchStrip.hasFocus() ? matchStrip
                    : catList.hasFocus() ? catList : rows;
            View next = root.findFocus().focusSearch(View.FOCUS_RIGHT);
            return next == null || !isIn(floor, next);
        }
        if (!up && !down) return false;
        if (head.hasFocus()) return up || focusStrip() || focusSport();
        if (matchStrip.hasFocus()) {
            lastCard = matchStrip.indexOfChild(matchStrip.getFocusedChild());
            return up ? filterBtn.requestFocus() : focusSport();
        }
        if (catList.hasFocus()) {
            if (up) return focusStrip() || filterBtn.requestFocus();
            if (!channels.isEmpty() && rowAdapter != null) {
                ListPager.focusRow(rows, Math.min(Math.max(0, lastRow), channels.size() - 1));
            }
            return true;
        }
        lastRow = focusedRow();
        return up && lastRow == 0 && focusSport();
    }

    private static boolean isIn(View parent, View v) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == parent) return true;
        return false;
    }

    private int focusedRow() {
        View row = rows == null ? null : rows.getFocusedChild();
        return row == null ? -1 : rows.getChildAdapterPosition(row);
    }

    private boolean focusSport() {
        if (rows.hasFocus()) lastRow = focusedRow();
        ListPager.focusRow(catList, Math.max(0, sportIds.indexOf(sportId)));
        return true;
    }

    /** The match card the remote last stood on, otherwise the first one. */
    private boolean focusStrip() {
        View last = matchStrip.getChildAt(lastCard);
        if (last != null && last.isFocusable() && last.requestFocus()) return true;
        return Ui.focusFirst(matchStrip);
    }

    private void loadCategories() {
        final Source s = App.get().source;
        if (s == null) return;
        status.setText(Lang.t("Loading…"));
        App.get().bg(new App.Job<List<Models.Category>>() {
            @Override public List<Models.Category> run() throws Exception { return s.liveCategories(); }
        }, new App.Done<List<Models.Category>>() {
            @Override public void done(List<Models.Category> value, Exception e) {
                // Without group names the matches can still be shown and resolved.
                if (e != null) App.logError("sportguide", e);
                if (value != null) {
                    allCategories.clear();
                    allCategories.addAll(value);
                }
                rebuildCategoryNames();
                lastFilter = App.get().store.categoryFilter();
                lastHidden = App.get().store.hiddenVersion();
                ensureFootballFeed();
                if (feed != null) resolveAllMatches(); else applyTvFilter();
            }
        });
    }

    private int feedIdForSport() {
        return Sport.feedId(sportId);
    }

    private void ensureFootballFeed() {
        if ("all".equals(sportId)) { loadAllFeeds(); return; }
        final int sid = feedIdForSport();
        if (sid == 0) {
            feed = null;
            refreshTopMatches();
            return;
        }
        if (feedLoading) return;
        long now = System.currentTimeMillis();
        if (feed != null && feed.sportId == sid
                && feed.isCurrent()) return;
        if (feed == null && now - feedLastAttempt < 60 * 1000L) return;
        feedLastAttempt = now;
        feedLoading = true;
        FootballFeed.get(c).load(sid, new FootballFeed.Callback() {
            @Override public void done(FootballFeed.Feed f) {
                feedLoading = false;
                if (!live()) { feedLastAttempt = 0; return; }   // coming back asks at once
                if ("all".equals(sportId)) { feed = null; ensureFootballFeed(); return; }
                if (f != null && f.sportId != feedIdForSport()) {
                    // The user switched section while this feed was loading.
                    feed = null;
                    feedLastAttempt = 0;
                    ensureFootballFeed();
                    return;
                }
                // A failed refresh keeps the list that is already on screen.
                if (f != null) feed = f.liveOnly();
                feedFailed = f == null;
                if (feedFailed) {
                    // tvmatchen hiccup: retry on our own instead of staying empty.
                    feedHandler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (!root.isAttachedToWindow()) return;
                            feedLastAttempt = 0;
                            ensureFootballFeed();
                        }
                    }, 20000);
                }
                try {
                    resolveAllMatches();
                    refreshTopMatches();
                } catch (Throwable ignored) {}
                // tvmatchen is always first; ESPN only fills gaps / empty or failed feeds.
                if (!BackupFeed.supports(sid)) return;
                // Deliberately not feedLoading: a slow backup must never block a sport switch.
                BackupFeed.get(c).fill(f, new int[]{sid}, new BackupFeed.Callback() {
                    @Override public void done(FootballFeed.Feed merged) {
                        if (!live() || merged == null || merged == f) return;
                        if (feedIdForSport() != sid || "all".equals(sportId)) {
                            if ("all".equals(sportId)) loadAllFeeds();
                            return;
                        }
                        feed = merged.liveOnly();
                        try {
                            resolveAllMatches();
                            refreshTopMatches();
                        } catch (Throwable ignored) {}
                    }
                });
            }
        });
    }

    /** Loads every sport side by side and merges them for the "Alla sporter" section. */
    private void loadAllFeeds() {
        if (feedLoading) return;
        if (feed != null && feed.sportId == 0 && feed.isCurrent()) return;
        // Without a network this would go round and round: a failed answer asks for a new one.
        if (feed == null && System.currentTimeMillis() - feedLastAttempt < 60_000L) return;
        feedLastAttempt = System.currentTimeMillis();
        feedLoading = true;
        status.setText(Lang.t("Loading matches…"));
        final java.util.Set<Integer> ids = new java.util.LinkedHashSet<>();
        for (String id : Sport.IDS) if (!"all".equals(id) && Sport.feedId(id) > 0) ids.add(Sport.feedId(id));
        final List<FootballFeed.Feed> got = new ArrayList<>();
        final int[] left = {ids.size()};
        final Runnable finish = new Runnable() {
            private boolean ran;
            @Override public void run() {
                if (ran) return;
                ran = true;
                feedLoading = false;
                if (!live()) { feedLastAttempt = 0; return; }   // coming back asks at once
                if (!"all".equals(sportId)) { ensureFootballFeed(); return; }
                feedFailed = got.isEmpty();
                if (!feedFailed) feed = mergeFeeds(got);
                resolveAllMatches();
                refreshTopMatches();
                // tvmatchen first; ESPN backup only adds matches it lacks.
                final FootballFeed.Feed base = feedFailed ? null : feed;
                BackupFeed.get(c).fill(base, BackupFeed.supportedIds(), new BackupFeed.Callback() {
                    @Override public void done(FootballFeed.Feed full) {
                        if (!live() || full == null || full == base) return;
                        if (!"all".equals(sportId)) return;
                        feed = full.liveOnly();
                        feed.sportId = 0;
                        resolveAllMatches();
                        refreshTopMatches();
                    }
                });
            }
        };
        for (int id : ids) {
            FootballFeed.get(c).load(id, new FootballFeed.Callback() {
                @Override public void done(FootballFeed.Feed f) {
                    if (f != null) got.add(f);
                    if (--left[0] == 0) finish.run();
                }
            });
        }
        feedHandler.postDelayed(finish, 20_000L);
    }

    /** Today's matches of every sport; coming days only when nothing at all is left today. */
    private static FootballFeed.Feed mergeFeeds(List<FootballFeed.Feed> all) {
        FootballFeed.Feed out = new FootballFeed.Feed(), later = new FootballFeed.Feed();
        for (FootballFeed.Feed f : all) {
            boolean today = f.isToday();
            (today ? out : later).matches.addAll(f.liveOnly().matches);
            if (!today && (later.date.isEmpty() || f.date.compareTo(later.date) < 0)) later.date = f.date;
            out.rawCount += f.rawCount;
        }
        out.date = FootballFeed.dayKey();
        if (out.matches.isEmpty() && !later.matches.isEmpty()) {
            later.rawCount = out.rawCount;
            out = later;
        }
        out.sportId = 0;
        out.asked = FootballFeed.dayKey();
        out.fetchedAt = System.currentTimeMillis();
        return out;
    }

    private static boolean isUsUkGroup(String name) {
        String n = Util.norm(name);
        for (String w : n.split(" ")) {
            if (w.equals("us") || w.equals("usa") || w.equals("uk")
                    || w.equals("united") || w.equals("states") || w.equals("kingdom")
                    || w.equals("america") || w.equals("american")
                    || w.equals("england") || w.equals("britain")
                    || w.equals("british") || w.equals("nfl") || w.equals("nba")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Groups the guide may link from. The user's choice always counts; sports other than
     * football and hockey may use US/UK groups too, where most of them are carried.
     */
    private MatchResolver.Groups guideGroups() {
        final java.util.Set<String> picked = new java.util.HashSet<>(App.get().store.sportGuideGroups());
        final java.util.Set<String> usUk = new java.util.HashSet<>();
        for (Models.Category cat : allCategories) if (isUsUkGroup(cat.name)) usUk.add(cat.id);
        return new MatchResolver.Groups() {
            @Override public boolean allowed(String group, String sport) {
                return picked.isEmpty() || picked.contains(group)
                        || !"football".equals(sport) && !"hockey".equals(sport) && usUk.contains(group);
            }
        };
    }

    /** Everything the matching depends on: the same key means the same answer. */
    private String resolveKey(FootballFeed.Feed f) {
        int hash = 0;
        for (FootballFeed.Match m : f.matches) hash = hash * 31 + (m.key() + m.broadcasterLabel).hashCode();
        com.npiptv.app.data.Store st = App.get().store;
        return f.date + "|" + f.sportId + "|" + hash + "|" + st.sportGuideGroups() + "|"
                + st.showWomenMatches() + "|" + st.manualVersion() + "|" + st.hiddenVersion() + "|" + st.seenVersion() + "|"
                + st.parentalEnabled() + "|" + st.guideOrder() + "|" + st.homeCountry() + "|" + System.identityHashCode(App.get().source) + "|" + allCategories.size()
                + "#" + App.get().epg.generation() + "|" + WorldGuide.generation();
    }

    /** The key without the TV schedules, which only add channels. */
    private static String fixedPart(String key) { return key.substring(0, key.lastIndexOf('#') + 1); }

    /** Matches every fixture to local channels on a worker thread. */
    private void resolveAllMatches() {
        final FootballFeed.Feed f = feed;
        final Source s = App.get().source;
        if (f == null || s == null) {
            applyTvFilter();
            return;
        }
        // Switching tabs back and forth must not redo the whole matching pass.
        final String key = resolveKey(f);
        if (key.equals(lastResolveKey)) {
            applyTvFilter();
            return;
        }
        // New schedules alone wait for the search that is running; done() then starts the next one.
        if (resolving && fixedPart(key).equals(fixedPart(resolvingKey))) return;
        resolvingKey = key;
        final int token = ++resolveToken;
        resolving = true;
        status.setText(channels.isEmpty() ? Lang.t("Finding channels…") : Lang.t("Updating channels…"));
        final List<FootballFeed.Match> work = f.filtered(App.get().store.showWomenMatches()).matches;
        final MatchResolver.Groups groups = guideGroups();
        final int savedSport = f.sportId;
        final boolean ahead = warming;
        final String savedKey = MatchActions.savedKey();
        App.get().bg(new App.Job<Map<String, List<MatchResolver.Hit>>>() {
            @Override public Map<String, List<MatchResolver.Hit>> run() throws Exception {
                if (!ahead) return find();
                int tid = android.os.Process.myTid(), usual = android.os.Process.getThreadPriority(tid);
                android.os.Process.setThreadPriority(usual + 5);   // the remote comes first
                try { return find(); } finally { android.os.Process.setThreadPriority(usual); }
            }

            private Map<String, List<MatchResolver.Hit>> find() throws Exception {
                // The last result at once, then the likeliest groups, then everything.
                Map<String, List<MatchResolver.Hit>> last = MatchActions.saved(savedSport, savedKey);
                showEarly(last, token);
                java.util.Set<String> usual = new java.util.HashSet<>();
                for (List<MatchResolver.Hit> list : last.values()) for (MatchResolver.Hit h : list) usual.add(h.channel.group);
                Map<String, List<MatchResolver.Hit>> hits = MatchActions.resolve(s, work, groups, usual,
                        new MatchActions.Early() {
                            @Override public void found(Map<String, List<MatchResolver.Hit>> value) { showEarly(value, token); }
                            @Override public boolean stopped() { return token != resolveToken; }
                        });
                if (!hits.isEmpty()) MatchActions.save(savedSport, savedKey, hits);
                return hits;
            }
        }, new App.Done<Map<String, List<MatchResolver.Hit>>>() {
            @Override public void done(Map<String, List<MatchResolver.Hit>> value, Exception e) {
                if (token != resolveToken) return;
                resolving = false;
                if (e != null || value == null) {
                    App.logError("sportguide", e);
                    status.setText(Lang.t("Could not find channels for the matches, trying again shortly"));
                    return;
                }
                lastResolveKey = key;
                matchHits.clear();
                matchHits.putAll(value);
                MatchActions.remember(value);
                channelsLoaded = true;
                applyTvFilter();
                if (feed == null) return;
                String now = resolveKey(feed);
                // Ahead of the first visit new schedules can wait: every one would search the whole list again.
                if (root.isAttachedToWindow() ? !now.equals(key) : warming && !fixedPart(now).equals(fixedPart(key))) resolveAllMatches();
            }
        });
    }

    /** Channels found before the whole pass is done: fills matches that have none yet. */
    private void showEarly(final Map<String, List<MatchResolver.Hit>> hits, final int token) {
        feedHandler.post(new Runnable() {
            @Override public void run() {
                if (token != resolveToken || !resolving || !live()) return;
                boolean added = false;
                for (Map.Entry<String, List<MatchResolver.Hit>> e : hits.entrySet()) {
                    List<MatchResolver.Hit> old = matchHits.get(e.getKey());
                    if (e.getValue().isEmpty() || old != null && !old.isEmpty()
                            && (old.get(0).score >= MatchResolver.LIKELY || e.getValue().get(0).score < MatchResolver.LIKELY)) continue;
                    matchHits.put(e.getKey(), e.getValue());
                    added = true;
                }
                if (!added) return;
                channelsLoaded = true;
                applyTvFilter();
            }
        });
    }

    private volatile int tvFilterToken;
    /** Health state the visible rows were filtered with; a finished test re-filters. */
    private volatile long healthVersionFiltered = -1;
    private long healthFilterAt;

    /** Builds the guide rows: channels of live matches first, then by kick-off. */
    private void applyTvFilter() {
        tvFilterToken++;
        HealthTest health = HealthTest.get(App.get());
        healthVersionFiltered = health.version();
        healthFilterAt = System.currentTimeMillis();
        final long now = System.currentTimeMillis();
        List<FootballFeed.Match> order = new ArrayList<>();
        if (feed != null) order.addAll(feed.matches);
        java.util.Collections.sort(order, new java.util.Comparator<FootballFeed.Match>() {
            @Override public int compare(FootballFeed.Match a, FootballFeed.Match b) {
                boolean la = a.start <= now, lb = b.start <= now;
                return la != lb ? (la ? -1 : 1) : Long.compare(a.start, b.start);
            }
        });
        // The rows may change order under the remote: stay on the same channel.
        int at = focusedRow();
        String focusedId = at >= 0 && at < channels.size() ? channels.get(at).id : null;
        baseChannels.clear();
        sportTypes.clear();
        rowMatch.clear();
        rowFixture.clear();
        // Suggestions become rows only when there is nothing better to show.
        for (int min : new int[]{MatchResolver.LIKELY, 0}) {
            for (FootballFeed.Match m : order) {
                List<MatchResolver.Hit> hits = matchHits.get(m.key());
                if (hits == null) continue;
                String type = Sport.fromFeedId(m.sportId);
                for (MatchResolver.Hit h : hits) {
                    if (h.score < min || h.score < MatchResolver.MANUAL && health.isBroken(h.channel.id)) continue;
                    if (rowMatch.containsKey(h.channel.id)) continue;
                    rowMatch.put(h.channel.id, h.score < MatchResolver.LIKELY ? ""
                            : m.timeLabel + "  " + m.title);
                    if (h.score >= MatchResolver.LIKELY) rowFixture.put(h.channel.id, m);
                    sportTypes.put(h.channel.id, type == null ? "other" : type);
                    baseChannels.add(h.channel);
                }
            }
            if (!baseChannels.isEmpty()) break;
        }
        channels.clear();
        channels.addAll(baseChannels);
        seenHeights = App.get().store.seenHeights();
        if (feed == null) ensureFootballFeed();
        sortByFilter();

        String word = Sport.channelWord(sportId, channels.size());
        status.setText(feed == null && feedLoading ? Lang.t("Loading matches…")
                : resolving && channels.isEmpty() ? Lang.t("Finding channels…") : channels.isEmpty()
                ? Lang.t("No ") + word + Lang.t(" right now")
                : channels.size() + " " + (channels.size() == 1 ? word.replace(Lang.n(2, "channels"), Lang.t("channel")) : word) + (resolving ? Lang.t("  ·  updating…") : ""));
        ensureEpg();
        refreshTopMatches();
        if (rowAdapter == null) {
            rowAdapter = new RowAdapter();
            rows.setAdapter(rowAdapter);
            rows.addItemDecoration(new Space(0, 2));
        } else {
            int moved = -1;
            for (int i = 0; focusedId != null && i < channels.size(); i++) {
                if (focusedId.equals(channels.get(i).id)) { moved = i; break; }
            }
            Ui.redrawList(start(), rows, rowAdapter, moved);
        }
        scheduleHealthRefresh();
        rows.post(new Runnable() {
            @Override public void run() {
                // Only when nothing at all has the focus: never pull it from the menu or a button.
                if (root.isAttachedToWindow() && root.getRootView().findFocus() == null) Ui.focusFirst(start());
            }
        });
    }

    private void sortByFilter() {
        final String filter = App.get().store.categoryFilter();
        if (filter == null || filter.trim().isEmpty() || !App.get().store.guideCountry().isEmpty()) {
            return;   // with a chosen country each match already has its channels in the right order
        }
        final String[] tokens = filter.split("[,;\\s]+");
        final Map<String, Integer> rank = new HashMap<>();
        for (Models.Category cat : allCategories) {
            if (cat.id != null) rank.put(cat.id, tokenIndex(cat.name, tokens));
        }
        java.util.Collections.sort(channels, new java.util.Comparator<Models.Channel>() {
            @Override public int compare(Models.Channel a, Models.Channel b) {
                Integer ra = rank.get(a.group);
                Integer rb = rank.get(b.group);
                int ia = ra == null ? 999 : ra;
                int ib = rb == null ? 999 : rb;
                return Integer.compare(ia, ib);   // stable: match order within a group
            }
        });
    }

    private static int tokenIndex(String category, String[] tokens) {
        if (category == null || category.isEmpty()) return 999;
        for (int i = 0; i < tokens.length; i++) {
            if (Util.matchesCategoryFilter(category, tokens[i])) return i;
        }
        return 999;
    }

    /** id -> name and lower-cased name -> name, rebuilt whenever allCategories changes. */
    private final java.util.Map<String, String> catNameById = new java.util.HashMap<>();
    private final java.util.Map<String, String> catNameByLower = new java.util.HashMap<>();

    private void rebuildCategoryNames() {
        catNameById.clear();
        catNameByLower.clear();
        for (Models.Category cat : allCategories) {
            if (cat.id != null && !catNameById.containsKey(cat.id)) catNameById.put(cat.id, cat.name);
        }
        for (Models.Category cat : allCategories) {
            if (cat.name == null) continue;
            String low = cat.name.toLowerCase(java.util.Locale.ROOT);
            if (!catNameByLower.containsKey(low)) catNameByLower.put(low, cat.name);
        }
    }

    private String categoryName(String id) {
        if (id == null || id.isEmpty()) return "";
        String n = catNameById.get(id);
        if (n != null) return n;
        // Some panels put the category NAME in category_id: recognise that too.
        n = catNameByLower.get(id.toLowerCase(java.util.Locale.ROOT));
        return n == null ? "" : n;
    }

    private void confirmHideChannel(final Models.Channel ch) {
        Dialogs.confirm(c, Lang.t("Hide channel"), ch.name + Lang.t(" will be removed from the list."), new Runnable() {
            @Override public void run() {
                App.get().store.hide("live", ch.id, ch.name);
                lastHidden = App.get().store.hiddenVersion();
                resolveAllMatches();
            }
        });
    }

    private void play(Models.Channel ch) {
        Source s = App.get().source;
        if (s == null) return;
        Players.Item it = new Players.Item();
        it.url = s.liveUrl(ch);
        it.altUrl = s.liveUrlAlt(ch);
        MatchActions.preferRaw(it);
        it.title = ch.name;
        Models.Program now = App.get().epg.now(ch);
        it.subtitle = now == null ? Lang.t("Live broadcast") : now.title;
        it.logo = ch.logo;
        it.live = true;
        it.epgId = ch.epgId;
        it.categoryId = ch.group;
        it.key = "live:" + ch.id;
        it.type = "live";
        it.id = ch.id;
        it.origin = "guide";
        MatchActions.addClock(it, rowFixture.get(ch.id));
        try {
            App.get().store.addRecent(ch);
            App.get().store.setLastChannel(ch.id);
        } catch (Exception ignored) {}
        Players.open(c, it);
    }

    private static class Match {
        Models.Program program;
        Models.Channel channel;
        int score;
    }

    private void addMatch(Map<String, Match> best, Models.Program p,
                          Models.Channel ch, int score) {
        if (score < 40) return;
        String key = Util.norm(p.title) + "|" + (p.start / 60000L);
        Match m = best.get(key);
        if (m == null || score > m.score) {
            Match nm = new Match();
            nm.program = p;
            nm.channel = ch;
            nm.score = score;
            best.put(key, nm);
        }
    }

    private void updateWomenButton() {
        if (womenBtn == null) return;
        boolean on = App.get().store.showWomenMatches();
        womenBtn.setText(on ? Lang.t("WOMEN'S MATCHES ON") : Lang.t("WOMEN'S MATCHES OFF"));
        womenBtn.setTextColor(on ? 0xFF06121F : Ui.DIM);
        womenBtn.setBackground(on
                ? Ui.ringBg(c, Ui.accent(c), Ui.accent(c), 7, 0)
                : Ui.ringBg(c, Ui.CARD, Ui.CARD_FOCUS, 7, Ui.LINE));
    }

    private void refreshTopMatches() {
        if (matchScroll == null || matchStrip == null) return;
        // Remember which card had focus; removeAllViews() would otherwise let
        // Android hand focus to the first view in the window (nav "Hem").
        Object focusKey = null;
        int focusIndex = -1;
        if (matchStrip.hasFocus()) {
            View f = matchStrip.getFocusedChild();
            if (f != null) {
                focusKey = f.getTag();
                focusIndex = matchStrip.indexOfChild(f);
            }
        }
        refreshTopMatchesInner();
        if (focusIndex >= 0) restoreMatchFocus(focusKey, focusIndex);
    }

    private void restoreMatchFocus(Object key, int index) {
        View target = null;
        int n = matchStrip.getChildCount();
        if (key != null) {
            for (int i = 0; i < n; i++) {
                View v = matchStrip.getChildAt(i);
                if (key.equals(v.getTag()) && v.isFocusable()) { target = v; break; }
            }
        }
        if (target == null) {
            // Nearest focusable card to the old position.
            for (int d = 0; d < n && target == null; d++) {
                int[] tries = {index - d, index + d};
                for (int i : tries) {
                    if (i < 0 || i >= n) continue;
                    View v = matchStrip.getChildAt(i);
                    if (v.isFocusable()) { target = v; break; }
                }
            }
        }
        if (target == null || !target.requestFocus()) focusSport();
    }

    private void refreshTopMatchesInner() {
        boolean epgReady = App.get().epg.isLoaded();
        if (feed == null) {
            matchStrip.removeAllViews();
            if (epgReady) {
                // EPG fallback below may still find something.
            } else {
                addInfoCard(Lang.t("Loading matches from tvmatchen…"));
                matchScroll.setVisibility(View.VISIBLE);
                return;
            }
        }

        matchStrip.removeAllViews();
        int cards = 0;

        if (feed != null) {
            List<FootballFeed.Match> tops = topEvents();
            if (!tops.isEmpty()) {
                addMatchLabel(feed);
                for (FootballFeed.Match m : tops) {
                    String title = m.title;
                    if (m.homeScore >= 0 && m.awayScore >= 0) {
                        title += "  " + m.homeScore + "–" + m.awayScore;
                    }
                    // The card shows tvmatchen's own broadcaster list. Local
                    // channels are only resolved when the card is clicked.
                    String own = ownChannels(m);
                    String channelText = !own.isEmpty() ? own : m.broadcasterLabel == null
                            || m.broadcasterLabel.isEmpty()
                            ? Lang.t("No channel information") : m.broadcasterLabel;
                    String src = m.source == null || m.source.isEmpty()
                            ? "" : m.source + "  ·  ";
                    addMatchCard(m.league, title, m.timeLabel + "  ·  " + src + channelText,
                            null, null, m);
                    cards++;
                }
            }
        }

        if (cards == 0 && epgReady) {
            long now = System.currentTimeMillis();
            Map<String, Match> best = new java.util.LinkedHashMap<>();
            int scanned = 0;
            for (Models.Channel ch : channels) {
                if (scanned++ >= 300) break;
                if (!App.get().epg.hasExact(ch)) continue;
                Models.Program p = App.get().epg.now(ch);
                if (p != null && Football.isFootball(p.title, p.desc)) {
                    addMatch(best, p, ch, Football.importance(p.title, p.desc));
                }
                Models.Program n = App.get().epg.next(ch);
                if (n != null && n.start - now <= 6 * 3600000L
                        && Football.isFootball(n.title, n.desc)) {
                    addMatch(best, n, ch, Football.importance(n.title, n.desc));
                }
            }
            List<Match> matches = new ArrayList<>(best.values());
            java.util.Collections.sort(matches, new java.util.Comparator<Match>() {
                @Override public int compare(Match a, Match b) {
                    if (a.score != b.score) return Integer.compare(b.score, a.score);
                    return Long.compare(a.program.start, b.program.start);
                }
            });
            while (matches.size() > 8) matches.remove(matches.size() - 1);
            if (!matches.isEmpty()) {
                addMatchLabel(null);
                for (Match m : matches) {
                    addMatchCard(Football.tag(m.program.title, m.program.desc),
                            m.program.title,
                            Util.hm(m.program.start) + "  ·  " + m.channel.name,
                            m.channel, m.program, null);
                    cards++;
                }
            }
        }

        if (cards == 0) {
            boolean women = App.get().store.showWomenMatches();
            boolean over = feed != null && feed.rawCount > 0;
            addInfoCard(feed == null && feedLoading ? Lang.t("Loading matches…")
                    : feed == null && feedFailed ? Lang.t("Could not load matches. Trying again…")
                    : (over ? Lang.t("No more matches today.") : Lang.t("No matches found today."))
                            + (women ? "" : Lang.t(" Women's matches are hidden.")));
            cards++;
        }
        matchScroll.setVisibility(View.VISIBLE);
    }

    private List<FootballFeed.Match> topEvents() {
        List<FootballFeed.Match> tops = new ArrayList<>();
        long now = System.currentTimeMillis();
        boolean showWomen = App.get().store.showWomenMatches();
        // Everything live right now, always.
        for (FootballFeed.Match m : feed.matches) {
            if (!showWomen && m.women) continue;
            if (m.start <= now && m.end > now) tops.add(m);
        }
        // Then tvmatchen's top events and important leagues, still to come.
        java.util.Set<String> have = new java.util.HashSet<>();
        for (FootballFeed.Match m : tops) have.add(m.key());
        if (tops.size() < 8) {
            for (FootballFeed.Match m : feed.matches) {
                if (!showWomen && m.women) continue;
                if (have.contains(m.key())) continue;
                if (m.end <= now) continue;
                int score = Football.importance(m.title, m.league);
                if (m.topPrio >= 0 || score >= 55) {
                    tops.add(m);
                    have.add(m.key());
                }
            }
        }
        // Last resort: tonight's games that tvmatchen does not rank (NBA/NHL
        // after midnight). Without this the guide looked empty every evening.
        if (tops.isEmpty()) {
            for (FootballFeed.Match m : feed.matches) {
                if (!showWomen && m.women) continue;
                if (m.end <= now) continue;
                tops.add(m);
                have.add(m.key());
            }
        }
        java.util.Collections.sort(tops, new java.util.Comparator<FootballFeed.Match>() {
            @Override public int compare(FootballFeed.Match a, FootballFeed.Match b) {
                long now = System.currentTimeMillis();
                boolean la = a.start <= now && a.end > now;
                boolean lb = b.start <= now && b.end > now;
                if (la != lb) return la ? -1 : 1;
                int pa = a.topPrio >= 0 ? a.topPrio : 99;
                int pb = b.topPrio >= 0 ? b.topPrio : 99;
                if (pa != pb) return Integer.compare(pa, pb);
                return Long.compare(a.start, b.start);
            }
        });
        while (tops.size() > 8) tops.remove(tops.size() - 1);
        return tops;
    }

    private void addMatchLabel(FootballFeed.Feed f) {
        LinearLayout label = Ui.col(c);
        label.setGravity(Gravity.CENTER_VERTICAL);
        boolean ahead = f != null && !f.isToday();
        label.addView(Ui.text(c, ahead ? Lang.t("UPCOMING") : Lang.t("TODAY'S"), 9, Ui.accent(c), true));
        label.addView(Ui.text(c, ahead ? Lang.t("MATCHES") : Lang.t("TOP MATCHES"), 9, Ui.accent(c), true));
        if (f != null) {
            TextView src = Ui.text(c, "TVMATCHEN " + Util.hm(f.fetchedAt), 7, Ui.DIM, false);
            src.setSingleLine(true);
            label.addView(src);
        }
        matchStrip.addView(label, new LinearLayout.LayoutParams(
                Ui.dp(c, 100), Ui.dp(c, 100)));
    }

    private void addInfoCard(String text) {
        LinearLayout card = Ui.col(c);
        Ui.pad(card, 12, 10, 12, 10);
        card.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1));
        card.addView(Ui.text(c, "INFO", 8, Ui.DIM, true));
        TextView title = Ui.text(c, text, 12, Ui.TEXT, true);
        title.setMaxLines(3);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(title);
        matchStrip.addView(card, new LinearLayout.LayoutParams(
                Ui.dp(c, 230), Ui.dp(c, 100)));
    }

    private void addMatchCard(String tagText, String titleText, String metaText,
                              final Models.Channel channel, final Models.Program program,
                              final FootballFeed.Match feedMatch) {
        long now = System.currentTimeMillis();
        boolean isNow = program != null
                ? program.isNow(now)
                : feedMatch != null && feedMatch.start <= now && feedMatch.end > now;
        LinearLayout card = Ui.col(c);
        Ui.pad(card, 10, 8, 10, 8);
        card.setBackground(isNow
                ? Ui.ringBg(c, Ui.alpha(Ui.accent(c), 0x2E), Ui.CARD_FOCUS, 9, Ui.accent(c))
                : Ui.ringBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE));
        TextView tag = Ui.text(c, (tagText == null ? Lang.t("FOOTBALL") : tagText.toUpperCase())
                + (isNow ? Lang.t("  ·  NOW") : ""), 8, isNow ? Ui.accent(c) : Ui.WARN, true);
        tag.setSingleLine(true);
        card.addView(tag);
        TextView title = Ui.text(c, titleText, 12, Ui.TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(title);
        TextView meta = Ui.text(c, metaText, 9, Ui.DIM, false);
        meta.setSingleLine(true);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(meta);
        Ui.focusable(card);
        card.setTag(feedMatch != null ? "f:" + feedMatch.key()
                : "e:" + (channel == null ? "" : channel.id) + "|"
                + (program == null ? "" : program.start + "|" + program.title));
        Ui.press(card, new Runnable() {
            @Override public void run() {
                if (feedMatch != null) {
                    List<MatchResolver.Hit> hits = matchHits.get(feedMatch.key());
                    Runnable changed = new Runnable() {
                        @Override public void run() { resolveAllMatches(); }
                    };
                    // Not resolved yet (or nothing found): look this one match up now.
                    if (hits == null || hits.isEmpty()) MatchActions.open(c, feedMatch, changed);
                    else MatchActions.choose(c, feedMatch, hits, changed);
                    return;
                }
                if (channel == null) return;
                if (program != null && program.end <= System.currentTimeMillis()
                        && channel.archive) {
                    Archive.play(c, channel, program);
                } else {
                    play(channel);
                }
            }
        }, new Runnable() {
            @Override public void run() {
                if (feedMatch != null) {
                    ChannelPicker.pick(c, feedMatch, new Runnable() {
                        @Override public void run() { resolveAllMatches(); }
                    });
                }
            }
        });
        matchStrip.addView(card, new LinearLayout.LayoutParams(
                Ui.dp(c, 210), Ui.dp(c, 100)));
    }

    /** Manual channel search for one match; stored per profile. */
    private void scheduleHealthRefresh() {
        healthRetries = 0;
        healthHandler.removeCallbacksAndMessages(null);
        healthHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!root.isAttachedToWindow()) return;   // a hidden guide must not re-filter
                HealthTest health = HealthTest.get(c);
                if (health.isLoaded()) {
                    // Payload update: only the status dot is redrawn, the same
                    // holders are kept and focus stays in the programme strip.
                    if (rowAdapter != null) rowAdapter.notifyItemRangeChanged(
                            0, rowAdapter.getItemCount(), RowAdapter.PAYLOAD_MARKS);
                    // A finished (or reset) test changes which channels are broken,
                    // so the rows must be filtered again instead of only redrawn.
                    // During a run it is throttled so rows do not vanish under the
                    // user's finger every few seconds.
                    if (health.version() != healthVersionFiltered) {
                        if (!health.isRunning() || System.currentTimeMillis() - healthFilterAt > 15000) {
                            applyTvFilter();
                        }
                    }
                } else {
                    health.refresh();
                    if (healthRetries++ < 12) healthHandler.postDelayed(this, 1200);
                }
                // Keep watching while a test runs so channels that turn out broken
                // disappear from the guide as soon as the test reaches them.
                if (health.isRunning() || health.isPaused()) healthHandler.postDelayed(this, 3000);
            }
        }, 1200);
    }

    /** "GRUPPER · ALLA" when nothing is narrowed, "GRUPPER 3" when it is. */
    private void updateGroupsButton() {
        if (filterBtn == null) return;
        int n = App.get().store.sportGuideGroups().size();
        filterBtn.setText(n == 0 ? Lang.t("GROUPS · ALL") : Lang.t("GROUPS ") + n);
        filterBtn.setTextColor(n == 0 ? Ui.accent(c) : 0xFF06121F);
        filterBtn.setBackground(n == 0
                ? Ui.ringBg(c, Ui.CARD, Ui.CARD_FOCUS, 7, Ui.LINE)
                : Ui.ringBg(c, Ui.accent(c), Ui.accent(c), 7, 0));
    }

    /** Library picker: which live groups tvmatchen may link channels from. */
    private void chooseGuideGroups() {
        final List<Models.Category> cats = new ArrayList<>();
        for (Models.Category cat : allCategories) {
            if (cat.id == null || cat.id.isEmpty()) continue;
            cats.add(cat);
        }
        java.util.Set<String> selected = App.get().store.sportGuideGroups();
        String[] labels = new String[cats.size()];
        boolean[] checked = new boolean[cats.size()];
        for (int i = 0; i < cats.size(); i++) {
            labels[i] = cats.get(i).name;
            checked[i] = selected.contains(cats.get(i).id);
        }
        Dialogs.checkList(c, Lang.t("Groups in the sports guide"),
                Lang.t("Choose which groups the sports guide may use channels from. ")
                        + Lang.t("\"All groups\" is on as long as nothing is selected – then ")
                        + Lang.t("all channels are used. For sports other than football and ice hockey, ")
                        + Lang.t("groups from the US and the UK are used as well."),
                Lang.t("All groups"), labels, checked, new Dialogs.CheckList() {
                    @Override public void toggled(int index, boolean checked) {
                        java.util.Set<String> out = new java.util.LinkedHashSet<>(
                                App.get().store.sportGuideGroups());
                        if (index >= 0 && index < cats.size()) {
                            if (checked) out.add(cats.get(index).id);
                            else out.remove(cats.get(index).id);
                        }
                        App.get().store.setSportGuideGroups(out);
                    }
                    @Override public void cleared() {
                        App.get().store.setSportGuideGroups(new java.util.ArrayList<String>());
                    }
                    @Override public void closed() {
                        updateGroupsButton();
                        resolveAllMatches();
                    }
                });
    }

    private void updateCountryButton() {
        countryBtn.setText(Lang.t("COUNTRY · ") + com.npiptv.app.data.VodFilter.label(App.get().store.homeCountry())
                .toUpperCase(java.util.Locale.getDefault()));
    }

    /** Whose channels are listed first: by language, or one of the countries with a TV schedule of their own. */
    private void chooseCountry() {
        final List<String> codes = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        codes.add("");
        labels.add(Lang.t("Automatic (by language)"));
        // The countries in the viewer's own list on top.
        java.util.Set<String> mine = new java.util.LinkedHashSet<>();
        for (String[] o : com.npiptv.app.data.VodFilter.options(allCategories)) mine.add(o[0]);
        mine.addAll(com.npiptv.app.data.VodFilter.codes());
        for (String code : mine) {
            if (!WorldGuide.has(code)) continue;
            codes.add(code);
            labels.add(com.npiptv.app.data.VodFilter.label(code));
        }
        int now = Math.max(0, codes.indexOf(App.get().store.guideCountry()));
        labels.set(now, "✓  " + labels.get(now));
        Dialogs.choose(c, Lang.t("Show channels from this country first"), labels.toArray(new String[0]), new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                App.get().store.setGuideCountry(codes.get(index));
                updateCountryButton();
                resolveAllMatches();
            }
        });
    }

    /** The match list names Swedish broadcasters: with another home country the card shows the viewer's own channels. */
    private String ownChannels(FootballFeed.Match m) {
        List<MatchResolver.Hit> hits = matchHits.get(m.key());
        if (hits == null || "se".equals(App.get().store.homeCountry())) return "";
        StringBuilder sb = new StringBuilder();
        for (MatchResolver.Hit h : hits.subList(0, Math.min(3, hits.size()))) {
            if (h.score >= MatchResolver.LIKELY) sb.append(sb.length() == 0 ? "" : ", ").append(h.channel.name);
        }
        return sb.toString();
    }

    private void chooseSections() {
        List<String> choices = new ArrayList<>(java.util.Arrays.asList(Sport.IDS));
        choices.remove("all");   // always there
        final String[] ids = choices.toArray(new String[0]);
        final String[] labels = new String[ids.length];
        final boolean[] checked = new boolean[ids.length];
        java.util.Set<String> selected = new java.util.HashSet<>();
        for (String v : App.get().store.sportSections().split(",")) {
            v = v.trim();
            if (!v.isEmpty()) selected.add(v);
        }
        for (int i = 0; i < ids.length; i++) {
            labels[i] = Sport.label(ids[i]);
            checked[i] = selected.contains(ids[i]);
        }
        Dialogs.checkList(c, Lang.t("Sports in the guide"),
                Lang.t("Choose which sports are shown in the sports guide."),
                null, labels, checked, new Dialogs.CheckList() {
                    @Override public void toggled(int index, boolean on) {
                        java.util.Set<String> out = new java.util.LinkedHashSet<>();
                        for (String v : App.get().store.sportSections().split(",")) {
                            v = v.trim();
                            if (!v.isEmpty()) out.add(v);
                        }
                        if (index >= 0 && index < ids.length) {
                            if (on) out.add(ids[index]);
                            else out.remove(ids[index]);
                        }
                        StringBuilder sb = new StringBuilder();
                        for (String v : out) {
                            if (sb.length() > 0) sb.append(",");
                            sb.append(v);
                        }
                        App.get().store.setSportSections(
                                sb.length() == 0 ? "football" : sb.toString());
                        reloadSportSections();
                    }
                    @Override public void cleared() {}
                    @Override public void closed() {
                        reloadSportSections();
                        feed = null;
                        feedLastAttempt = 0;
                        ensureFootballFeed();
                        applyTvFilter();
                        Ui.redrawList(root, catList, sportAdapter);
                    }
                });
    }

    private boolean reloadSportSections() {
        String csv = App.get().store.sportSections();
        if (csv == null) csv = "football";
        if (csv.equals(sportSectionsSeen) && !sportIds.isEmpty()) return false;
        sportSectionsSeen = csv;
        sportIds.clear();
        java.util.Set<String> selected = new java.util.HashSet<>();
        for (String v : csv.split(",")) {
            v = v.trim();
            if (!v.isEmpty()) selected.add(v);
        }
        for (String id : Sport.IDS) {
            if (selected.contains(id)) sportIds.add(id);
        }
        if (sportIds.isEmpty()) sportIds.add("football");
        if (!sportIds.contains("all")) sportIds.add(0, "all");
        boolean changed = !sportIds.contains(sportId);
        if (changed) sportId = sportIds.get(sportIds.size() > 1 ? 1 : 0);
        Ui.redrawList(root, catList, sportAdapter);
        return changed;
    }

    private void selectSport(String id) {
        if (!sportIds.contains(id)) return;
        boolean sectionChanged = !id.equals(sportId);
        sportId = id;
        Ui.redrawList(root, catList, sportAdapter);
        if (sectionChanged) { lastCard = lastRow = 0; feed = null; feedLastAttempt = 0; matchHits.clear(); lastResolveKey = ""; }
        ensureFootballFeed();
        applyTvFilter();
    }

    private void showSportActions(String id) {
        String label = Sport.label(id);
        final List<Models.Channel> list = sportChannels(id);
        if (list.isEmpty()) {
            Dialogs.info(c, label, id.equals(sportId) ? Lang.t("No ") + Sport.channelWord(id, 0) + Lang.t(" right now.")
                    : Lang.t("Open ") + label + Lang.t(" first to load the channels."));
            return;
        }
        Dialogs.choose(c, label, new String[]{
                Lang.t("Test ") + list.size() + (list.size() == 1 ? Lang.t(" channel") : Lang.n(list.size(), " channels"))
        }, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index == 0) startHealthTest(list);
            }
        });
    }

    private void showChannelActions(final Models.Channel ch) {
        ChannelMenu.show(c, ch, new Runnable() {
            @Override public void run() {
                resolveAllMatches();
                Ui.redrawList(start(), rows, rowAdapter);
            }
        }, new Runnable() {
            @Override public void run() { confirmHideChannel(ch); }
        });
    }

    private void startHealthTest(final List<Models.Channel> list) {
        MiniPlayer.askStop(c, new Runnable() {
            @Override public void run() {
                HealthTest test = HealthTest.get(c);
                if (test.startSubset(list)) {
                    Dialogs.info(c, Lang.t("Channel test started"), Lang.t("Testing ") + list.size()
                            + Lang.n(list.size(), " channels in the background. Open Channel test for progress."));
                } else {
                    Dialogs.info(c, Lang.t("Channel test"), Lang.t("A test is already running. Cancel it first in Channel test."));
                }
            }
        });
    }

    private List<Models.Channel> sportChannels(String id) {
        if (id.equals(sportId)) return new ArrayList<>(channels);
        List<Models.Channel> out = new ArrayList<>();
        for (Models.Channel ch : baseChannels) {
            String type = sportTypes.get(ch.id);
            if ("all".equals(id) ? type != null : id.equals(type)) out.add(ch);
        }
        return out;
    }

    /* ---------------- adapters ---------------- */

    private class SportAdapter extends RecyclerView.Adapter<SportAdapter.H> {
        class H extends RecyclerView.ViewHolder {
            final LinearLayout box;
            final TextView label;
            H(LinearLayout v) { super(v); box = v; label = (TextView) v.getChildAt(0); }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout box = Ui.col(c);
            Ui.pad(box, 12, 7, 12, 7);
            box.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
            TextView label = Ui.text(c, "", 12, Ui.DIM, false);
            label.setSingleLine(true);
            // Not MATCH_PARENT: a reused tab would keep the width of its old name ("Hoc").
            box.addView(label, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Ui.focusable(box);
            final H holder = new H(box);
            Ui.pressIndexed(box, holder, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < sportIds.size()) selectSport(sportIds.get(pos));
                }
            }, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < sportIds.size()) showSportActions(sportIds.get(pos));
                }
            });
            return holder;
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final String id = sportIds.get(position);
            boolean on = id.equals(sportId);
            holder.label.setText(Sport.label(id));
            holder.label.setTextColor(on ? Ui.TEXT : Ui.DIM);
            holder.box.setBackground(on
                    ? Ui.ringBg(c, Ui.alpha(Ui.accent(c), 0x33), Ui.CARD_FOCUS, 8, Ui.accent(c))
                    : Ui.ringBg(c, Ui.CARD, Ui.CARD_FOCUS, 8, Ui.LINE));
        }

        @Override public int getItemCount() { return sportIds.size(); }
    }

    private class RowAdapter extends RecyclerView.Adapter<RowAdapter.H> {
        private static final int MAX_CELLS = 32;
        /** Partial bind: only the health dot and favourite star. */
        static final String PAYLOAD_MARKS = "marks";
        /** Favourite ids, rebuilt lazily after any data change (not per bound row). */
        private java.util.Set<String> favIds = new java.util.HashSet<>();
        private boolean favDirty = true;

        {
            registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
                @Override public void onChanged() { favDirty = true; }
                @Override public void onItemRangeChanged(int s, int n) { favDirty = true; }
                @Override public void onItemRangeInserted(int s, int n) { favDirty = true; }
                @Override public void onItemRangeRemoved(int s, int n) { favDirty = true; }
            });
        }

        private boolean isFav(String id) {
            if (favDirty) {
                favDirty = false;
                try { favIds = App.get().store.favoriteIds("live"); }
                catch (Exception ignored) { favIds = new java.util.HashSet<>(); }
            }
            return favIds.contains(id);
        }

        class H extends RecyclerView.ViewHolder {
            final LinearLayout box, left;
            final View dot;
            final TextView star;
            final LogoView logo;
            final TextView name, num, empty;
            final HorizontalScrollView scroller;
            final LinearLayout strip;
            /** Fixed pool of programme cells, filled in by onBindViewHolder. */
            final LinearLayout[] cells = new LinearLayout[MAX_CELLS];
            final TextView[] cellTime = new TextView[MAX_CELLS];
            final TextView[] cellTitle = new TextView[MAX_CELLS];
            final Models.Program[] cellProg = new Models.Program[MAX_CELLS];
            /** What the strip currently shows; the scroll position resets only when it changes. */
            String shownChannel;
            long shownWindow = Long.MIN_VALUE;
            H(LinearLayout v) {
                super(v);
                box = v;
                left = (LinearLayout) v.getChildAt(0);
                logo = (LogoView) left.getChildAt(0);
                dot = left.getChildAt(2);
                star = (TextView) left.getChildAt(3);
                LinearLayout col = (LinearLayout) left.getChildAt(1);
                name = (TextView) col.getChildAt(0);
                num = (TextView) col.getChildAt(1);
                scroller = (HorizontalScrollView) v.getChildAt(1);
                LinearLayout wrap = (LinearLayout) scroller.getChildAt(0);
                strip = (LinearLayout) wrap.getChildAt(0);
                empty = (TextView) wrap.getChildAt(1);
            }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout row = Ui.row(c, 10);
            Ui.pad(row, 0, 4, 0, 4);

            LinearLayout left = Ui.row(c, 10);
            left.setBackground(Ui.ringBg(c, Ui.BG_SOFT, Ui.CARD_FOCUS, 8, 0));
            Ui.pad(left, 12, 8, 12, 8);
            LogoView logo = new LogoView(c, 54, 38, 7);
            left.addView(logo, new LinearLayout.LayoutParams(Ui.dp(c, 54), Ui.dp(c, 38)));
            LinearLayout col = Ui.col(c);
            TextView name = Ui.text(c, "", 14, Ui.TEXT, true);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView num = Ui.text(c, "", 10, Ui.DIM, false);
            num.setSingleLine(true);
            num.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name);
            col.addView(num);
            left.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            View dot = new View(c);
            dot.setBackground(Ui.shape(0xFF5E6B80, 99, c, 0, 0));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    Ui.dp(c, 10), Ui.dp(c, 10));
            dlp.leftMargin = Ui.dp(c, 3);
            left.addView(dot, dlp);
            TextView star = Ui.text(c, "★", 11, 0x33FFFFFF, true);
            star.setPadding(Ui.dp(c, 3), 0, Ui.dp(c, 1), 0);
            star.setBackground(Ui.ringBg(c, 0, Ui.CARD_FOCUS, 6, 0));
            Ui.focusable(star);
            left.addView(star);
            row.addView(left, new LinearLayout.LayoutParams(Ui.dp(c, 260), Ui.dp(c, 76)));
            left.setClickable(true);
            left.setFocusable(true);

            HorizontalScrollView sc = new HorizontalScrollView(c);
            sc.setFocusable(false);   // no ring of its own: the remote would vanish here
            sc.setHorizontalScrollBarEnabled(false);
            sc.setFillViewport(true);
            LinearLayout wrap = Ui.col(c);
            sc.addView(wrap, new HorizontalScrollView.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout strip = Ui.row(c, 4);
            wrap.addView(strip);
            TextView empty = Ui.text(c, "", 12, Ui.DIM, false);
            empty.setPadding(Ui.dp(c, 10), Ui.dp(c, 10), 0, 0);
            wrap.addView(empty);
            row.addView(sc, new LinearLayout.LayoutParams(0, Ui.dp(c, 76), 1));
            final H holder = new H(row);
            // Click/hold listeners once per holder; channel found by position.
            Ui.pressIndexed(holder.star, holder, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos >= channels.size()) return;
                    try { App.get().store.toggleFavorite("live", channels.get(pos).id); }
                    catch (Exception ignored) {}
                    if (rowAdapter != null) rowAdapter.notifyItemChanged(pos, PAYLOAD_MARKS);
                }
            }, null);
            Ui.pressIndexed(holder.left, holder, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < channels.size()) play(channels.get(pos));
                }
            }, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < channels.size()) showChannelActions(channels.get(pos));
                }
            });
            // Programme cells are built once (hidden until used) and only re-filled on bind.
            for (int i = 0; i < MAX_CELLS; i++) {
                LinearLayout cell = Ui.col(c);
                Ui.pad(cell, 10, 7, 10, 7);
                TextView time = Ui.text(c, "", 10, Ui.DIM, true);
                cell.addView(time);
                TextView title = Ui.text(c, "", 13, Ui.TEXT, false);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                cell.addView(title);
                Ui.focusable(cell);
                cell.setTag(Integer.valueOf(i));
                cell.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                    @Override public void onFocusChange(View v, boolean hasFocus) {
                        if (!hasFocus) return;
                        int target = Math.max(0, v.getLeft() - Ui.dp(c, 120));
                        holder.scroller.smoothScrollTo(target, 0);
                    }
                });
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        int pos = holder.getBindingAdapterPosition();
                        if (pos == RecyclerView.NO_POSITION || pos >= channels.size()) return;
                        Models.Channel ch = channels.get(pos);
                        Object idx = v.getTag();
                        Models.Program p = idx instanceof Integer ? holder.cellProg[(Integer) idx] : null;
                        if (p == null) { play(ch); return; }
                        if (ch.archive && p.end <= System.currentTimeMillis()) Archive.play(c, ch, p);
                        else play(ch);
                    }
                });
                cell.setVisibility(View.GONE);
                holder.cells[i] = cell;
                holder.cellTime[i] = time;
                holder.cellTitle[i] = title;
                holder.strip.addView(cell, new LinearLayout.LayoutParams(Ui.dp(c, 112), Ui.dp(c, 68)));
            }
            return holder;
        }

        @Override public void onBindViewHolder(H holder, int position, List<Object> payloads) {
            if (!payloads.isEmpty() && payloads.contains(PAYLOAD_MARKS)
                    && position < channels.size()) {
                boolean only = true;
                for (Object o : payloads) if (!PAYLOAD_MARKS.equals(o)) { only = false; break; }
                if (only) { bindMarks(holder, channels.get(position)); return; }
            }
            onBindViewHolder(holder, position);
        }

        private void bindMarks(H holder, Models.Channel ch) {
            HealthTest ht = HealthTest.get(c);
            HealthTest.Result hr = ht.isLoaded() ? ht.get(ch.id) : null;
            holder.dot.setBackground(Ui.shape(
                    Ui.healthColor(hr == null ? "" : hr.state), 99, c, 0, 0));
            holder.star.setTextColor(isFav(ch.id) ? Ui.accent(c) : 0x33FFFFFF);
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Models.Channel ch = channels.get(position);
            holder.name.setText(ch.name);
            String match = rowMatch.get(ch.id);
            String under = match != null && !match.isEmpty() ? match
                    : ch.num == null || ch.num.isEmpty() ? "" : Lang.t("Channel ") + ch.num;
            Integer real = seenHeights.get(ch.id);
            // The name promises more than the channel sent when it was played.
            if (real != null && MatchResolver.quality(ch.name, real) < MatchResolver.quality(ch.name, 0)) {
                under = Lang.t("Broadcasts ") + real + "p" + (under.isEmpty() ? "" : "  ·  " + under);
            }
            holder.num.setText(under);
            HealthTest ht = HealthTest.get(c);
            HealthTest.Result hr = ht.isLoaded() ? ht.get(ch.id) : null;
            holder.dot.setBackground(Ui.shape(
                    Ui.healthColor(hr == null ? "" : hr.state), 99, c, 0, 0));
            boolean fav = isFav(ch.id);
            holder.star.setTextColor(fav ? Ui.accent(c) : 0x33FFFFFF);
            holder.logo.setImage(ch.logo, ch.name);

            long end = windowStart + 6 * 3600000L;
            Epg epg = App.get().epg;
            List<Models.Program> found = epg.isLoaded()
                    ? epg.between(ch, windowStart, end) : new ArrayList<Models.Program>();
            if (found.isEmpty()) {
                for (int i = 0; i < MAX_CELLS; i++) {
                    holder.cells[i].setVisibility(View.GONE);
                    holder.cellProg[i] = null;
                }
                holder.empty.setVisibility(View.VISIBLE);
                holder.empty.setText(epgWaiting ? Lang.t("Loading the TV guide…") : Lang.t("No programme information"));
                holder.shownChannel = ch.id;
                holder.shownWindow = windowStart;
                holder.scroller.scrollTo(0, 0);
                return;
            }
            holder.empty.setVisibility(View.GONE);

            long now = System.currentTimeMillis();
            int n = Math.min(found.size(), MAX_CELLS);
            for (int i = 0; i < MAX_CELLS; i++) {
                LinearLayout cell = holder.cells[i];
                if (i >= n) {
                    cell.setVisibility(View.GONE);
                    holder.cellProg[i] = null;
                    continue;
                }
                Models.Program p = found.get(i);
                holder.cellProg[i] = p;
                boolean live = p.start <= now && p.end > now;
                long minutes = Math.max(15, (p.end - p.start) / 60000L);
                int minWidth = live ? 240 : 112;
                int maxWidth = live ? 420 : 360;
                int widthDp = (int) Math.max(minWidth, Math.min(maxWidth, minutes * 2.3));
                cell.setBackground(live
                        ? Ui.ringBg(c, Ui.alpha(Ui.accent(c), 0x33), Ui.CARD_FOCUS, 8, Ui.accent(c))
                        : Ui.ringBg(c, Ui.BG_SOFT, Ui.CARD_FOCUS, 8, Ui.LINE));
                TextView time = holder.cellTime[i];
                time.setText(Util.hm(p.start) + (live ? Lang.t("  \u00b7  NOW") : ""));
                time.setTextColor(live ? Ui.accent(c) : Ui.DIM);
                TextView title = holder.cellTitle[i];
                title.setText(p.title);
                title.setTextSize(live ? 14 : 13);
                title.setTextColor(Ui.TEXT);
                title.setTypeface(null, live ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                title.setSingleLine(!live);
                title.setMaxLines(live ? 2 : 1);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) cell.getLayoutParams();
                int w = Ui.dp(c, widthDp);
                if (lp.width != w) { lp.width = w; cell.setLayoutParams(lp); }
                cell.setVisibility(View.VISIBLE);
            }
            if (!ch.id.equals(holder.shownChannel) || holder.shownWindow != windowStart) {
                holder.shownChannel = ch.id;
                holder.shownWindow = windowStart;
                holder.scroller.scrollTo(0, 0);
            }
        }

        @Override public int getItemCount() { return channels.size(); }
    }
}
