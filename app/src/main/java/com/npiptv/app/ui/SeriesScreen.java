package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;
import com.npiptv.app.data.VodFilter;

import java.util.ArrayList;
import java.util.List;

/** Series library: category rail, poster grid and season/episode detail. */
public class SeriesScreen implements Screen {
    private final Context c;
    private final FrameLayout root;
    private final MovieScreen.PanelFrame rightWrap;
    private final android.widget.ScrollView detailScroll;
    private final android.widget.ImageView backdropView;
    private final RecyclerView catList, grid;
    private final LinearLayout detail;
    private final TextView status;
    private Loader loader;
    private TextView filterBtn;

    private final List<Models.Category> allCategories = new ArrayList<>();
    private final LinearLayout cats;
    private final List<Models.Category> categories = new ArrayList<>();
    private final List<Models.Series> series = new ArrayList<>();
    private final List<Models.Season> seasons = new ArrayList<>();
    private final java.util.Map<String, List<Models.Season>> seasonCache = new java.util.HashMap<>();

    private CatAdapter catAdapter;
    private FolderNav folders;
    /** What the group list shows: {@link #categories} with the countries folded. */
    private LandRows lands;
    private SeriesAdapter seriesAdapter;
    private String catId = "";
    private Models.Series selected;
    private int season = 1;
    /** Set when OK opened the panel: focus goes to the first episode once loaded. */
    private boolean openFocusPending;
    private volatile int loadToken;
    private int seasonToken;
    /** Keyset cursor: rowid of the last row read (0 = start). */
    private long lastRow;
    private boolean loadingMore, hasMore;
    private static final int PAGE = 60;
    /** The next page is fetched this many posters before the end, so that a held key never has to wait. */
    private static final int AHEAD = 40;
    private boolean first = true;
    private final android.os.Handler detailHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    /** All groups from the source; {@link #allCategories} is what parental control leaves of them. */
    private final List<Models.Category> sourceCategories = new ArrayList<>();
    /** Ids and names of the groups parental control hides. Replaced, never changed: read from workers too. */
    private volatile java.util.Set<String> blocked = java.util.Collections.emptySet();
    private String lastFilter = "";
    private int lastHidden = -1;

    /* Search inside Serier: own query + own group filter (never stored). */
    private TextView searchBtn, groupsBtn, searchGroupsBtn;
    private VodChips chips;
    private LinearLayout searchBar;
    private android.widget.EditText searchInput;
    private String searchQuery = "";
    private final java.util.Set<String> searchGroups = new java.util.LinkedHashSet<>();
    private final android.os.Handler searchHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable searchTask = new Runnable() {
        @Override public void run() { onQuery(); }
    };
    /* Live progress of the running search (written by the search thread, painted on UI). */
    private volatile int searchDone, searchTotal;
    /** True while a search was cancelled by typing and must be rerun even for the same query. */
    private boolean searchStale;
    /** The running search repeats the last one (catalogue still loading): keep the scroll position. */
    private boolean searchAgain;
    private boolean searching;
    private final Runnable searchPaint = new Runnable() {
        @Override public void run() {
            if (!searching) return;
            int total = searchTotal, done = searchDone;
            status.setText(Lang.t("Searching series")
                    + (total > 0 ? " " + Loader.thousands(Math.min(done, total)) + " / " + Loader.thousands(total) : "")
                    + "…");
            searchHandler.postDelayed(this, 250);
        }
    };
    private static final int SEARCH_LIMIT = 240;

    public SeriesScreen(Context c) {
        this.c = c;
        root = new FrameLayout(c);
        root.setBackgroundColor(Ui.BG);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        cats = Ui.col(c);
        cats.setBackgroundColor(Ui.BG_SOFT);
        Ui.pad(cats, 10, 22, 10, 16);
        row.addView(cats, new LinearLayout.LayoutParams(
                Ui.dp(c, Ui.isCompact(c) ? 208 : 258), ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout catHeader = Ui.row(c, 6);
        catHeader.setGravity(Gravity.CENTER_VERTICAL);
        catHeader.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 4), Ui.dp(c, 8));
        TextView catHead = Ui.text(c, Lang.t("GROUPS"), 11, Ui.DIM, true);
        catHead.setLetterSpacing(0.14f);
        catHead.setSingleLine(true);
        catHeader.addView(catHead, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        filterBtn = Ui.text(c, Lang.t("FILTER"), 10, Ui.accent(c), true);
        filterBtn.setPadding(Ui.dp(c, 6), Ui.dp(c, 3), Ui.dp(c, 6), Ui.dp(c, 3));
        filterBtn.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 6, 0, 0));
        Ui.focusable(filterBtn);
        filterBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editCategoryFilter(); }
        });
        catHeader.addView(filterBtn);
        cats.addView(catHeader);
        catList = new RecyclerView(c);
        catList.setLayoutManager(Ui.list(c));
        cats.addView(catList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout center = Ui.col(c);
        Ui.pad(center, 24, 22, 18, 16);
        row.addView(center, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout head = Ui.row(c, 10);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.icon(c, R.drawable.ic_series, 20, Ui.accent(c)));
        boolean tv = Ui.isTelevision(c);
        head.addView(Ui.text(c, Lang.t("Series"), 26, Ui.TEXT, true), new LinearLayout.LayoutParams(
                tv ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, tv ? 1 : 0));
        status = Ui.text(c, "", 12, Ui.DIM, false);
        groupsBtn = chip(Lang.t("SHOW GROUPS · ALL"));
        groupsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseGroups(); }
        });
        chips = new VodChips(c, "series", chip(""), chip(""), new Runnable() {
            @Override public void run() { applyCategoryFilter(); loadSeries(); }
        });
        ViewGroup bar = FlowRow.beside(head);
        bar.addView(chips.sortBtn);
        bar.addView(chips.regionBtn);
        bar.addView(groupsBtn);
        center.addView(head);
        center.addView(buildSearchBar());
        chips.link(groupsBtn, searchBtn, searchInput, searchGroupsBtn);
        status.setPadding(0, Ui.dp(c, 8), 0, 0);   // own line: the buttons fill the title row
        center.addView(status);

        grid = new RecyclerView(c);
        grid.setLayoutManager(new GridLayoutManager(c, 5));
        grid.setFocusable(false);
        grid.setHasFixedSize(true);
        // Focus changes animate the ring, so row animations only add jank.
        grid.setItemAnimator(null);
        grid.setItemViewCacheSize(20);
        grid.setClipChildren(false);
        grid.setPadding(0, Ui.dp(c, 12), 0, 0);
        grid.setClipToPadding(false);
        center.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        lands = new LandRows(root, catList);
        folders = new FolderNav(catList, grid, new FolderNav.Host() {
            @Override public int selected() { return selectedFolder(); }
            @Override public boolean okStays() { return true; }
            @Override public boolean fold(int pos, boolean openOnly) { return lands.fold(pos, openOnly); }
            @Override public boolean foldUp(int pos) { return lands.foldUp(pos); }
            @Override public View whenEmpty() { return loadingMore ? null : searchInput; }
            @Override public void open(int pos) {
                catId = lands.rows.get(pos).id;
                Ui.redrawList(root, catList, catAdapter);
                loadSeries();
            }
        });

        // Full-screen detail view on top of the library (opened with OK on a poster).
        rightWrap = new MovieScreen.PanelFrame(c);
        rightWrap.setBackgroundColor(Ui.BG);
        rightWrap.setClickable(true);
        root.addView(rightWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        backdropView = new android.widget.ImageView(c);
        backdropView.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        backdropView.setAlpha(0.32f);
        rightWrap.addView(backdropView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View scrim = new View(c);
        scrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Ui.alpha(Ui.BG, 0xF0), Ui.alpha(Ui.BG, 0xB0), Ui.alpha(Ui.BG, 0x60)}));
        rightWrap.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        android.widget.ScrollView scroll = new android.widget.ScrollView(c);
        detailScroll = scroll;
        scroll.setFillViewport(true);
        rightWrap.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        detail = Ui.col(c);
        Ui.pad(detail, 36, 30, 36, 30);
        scroll.addView(detail, new android.widget.ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        grid.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int w = r - l - grid.getPaddingLeft() - grid.getPaddingRight();
                if (w <= 0) return;
                int span = Math.max(3, w / Ui.dp(c, 132));
                GridLayoutManager lm = (GridLayoutManager) grid.getLayoutManager();
                if (lm.getSpanCount() != span) lm.setSpanCount(span);
            }
        });
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                if (dy <= 0 || loadingMore || !hasMore) return;
                RecyclerView.LayoutManager lm = grid.getLayoutManager();
                if (lm == null || seriesAdapter == null) return;
                int last = ((androidx.recyclerview.widget.LinearLayoutManager) lm)
                        .findLastVisibleItemPosition();
                if (last >= seriesAdapter.getItemCount() - AHEAD) loadMore();
            }
        });
        Busy.placeholders(grid, status);
        placeholder();
    }

    @Override public View view() { return root; }
    @Override public View side() { return cats; }

    @Override public void onResume() {
        if (played && panelOpen() && selected != null) showLastEpisode();
        played = false;
        if (first) { first = false; loadCategories(); return; }
        String filter = App.get().store.categoryFilter("series");
        int hidden = App.get().store.hiddenVersion();
        if (!filter.equals(lastFilter) || hidden != lastHidden) {
            lastFilter = filter;
            lastHidden = hidden;
            applyCategoryFilter();
            loadSeries();
        }
    }

    @Override public boolean onBack() {
        if (rightWrap.getVisibility() == View.VISIBLE) {
            closePanel();
            return true;
        }
        // Then the search is unwound: text first, then its group filter.
        if (!searchQuery.isEmpty() || searchInput.getText().length() > 0) {
            searchInput.setText("");
            searchHandler.removeCallbacks(searchTask);
            onQuery();
            searchInput.requestFocus();
            return true;
        }
        if (!searchGroups.isEmpty()) {
            searchGroups.clear();
            updateChips();
            if (searchGroupsBtn.hasFocus()) searchGroupsBtn.requestFocus();
            return true;
        }
        return folders.back();
    }

    @Override public boolean onKey(android.view.KeyEvent e) { return rightWrap.getVisibility() != View.VISIBLE && folders.onKey(e); }

    @Override public void onReselect() { if (panelOpen()) closePanel(); }

    @Override public boolean onEnter() { folders.enter(); return true; }

    /** The open folder; "Alla" when it is no longer in the list. */
    private int selectedFolder() { return lands.selected(catId); }

    private void loadCategories() {
        final Source s = App.get().source;
        if (s == null) return;
        final Loader catLoader = Loader.start(c, status,
                Lang.t("Loading groups"), "poster", null);
        App.get().bg(new App.Job<List<Models.Category>>() {
            @Override public List<Models.Category> run() throws Exception { return s.seriesCategories(); }
        }, new App.Done<List<Models.Category>>() {
            @Override public void done(List<Models.Category> value, Exception e) {
                catLoader.stop(null);
                if (e != null) {
                    first = true;   // the next visit tries again
                    status.setText(Lang.t("Could not load the groups. Open Series again to retry."));
                    return;
                }
                sourceCategories.clear();
                if (value != null) sourceCategories.addAll(value);
                lastFilter = App.get().store.categoryFilter("series");
                lastHidden = App.get().store.hiddenVersion();
                applyCategoryFilter();
                if (catAdapter == null) {
                    catAdapter = new CatAdapter();
                    catList.setAdapter(catAdapter);
                    catList.addItemDecoration(new Space(0, 2));
                }
                loadSeries();
            }
        });
    }

    private void loadSeries() {
        // Invalidate in-flight search/page answers so an empty state always wins.
        ++loadToken;
        stopSearchPaint();
        lastRow = 0;
        hasMore = true;
        loadingMore = false;
        if (grid.hasFocus()) folders.focusFolder();   // the focused poster is about to disappear
        series.clear();
        if (seriesAdapter != null) seriesAdapter.notifyDataSetChanged();
        if (!searchQuery.isEmpty()) { runSearch(); return; }
        loadPage(true);
    }

    /* ---------------- search ---------------- */

    private TextView chip(String label) {
        TextView t = Ui.text(c, label, 12, Ui.DIM, true);
        t.setSingleLine(true);
        t.setMaxWidth(Ui.dp(c, 260));
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(Ui.dp(c, 14), Ui.dp(c, 7), Ui.dp(c, 14), Ui.dp(c, 7));
        t.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1));
        Ui.focusable(t);
        return t;
    }

    private static void styleChip(Context c, TextView t, String label, boolean on) {
        t.setText(label);
        t.setTextColor(on ? Ui.TEXT : Ui.DIM);
        t.setBackground(on
                ? Ui.ringBg(c, Ui.alpha(Ui.accent(c), 0x33), Ui.CARD_FOCUS, 9, Ui.accent(c))
                : Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1));
    }

    private TextView searchButton() {
        TextView t = chip(Lang.t("SEARCH"));
        t.setGravity(android.view.Gravity.CENTER);
        t.setTextSize(14);
        t.setPadding(Ui.dp(c, 18), Ui.dp(c, 10), Ui.dp(c, 18), Ui.dp(c, 10));
        android.graphics.drawable.Drawable ic = c.getResources().getDrawable(R.drawable.ic_search).mutate();
        ic.setBounds(0, 0, Ui.dp(c, 16), Ui.dp(c, 16));
        ic.setColorFilter(Ui.accent(c), android.graphics.PorterDuff.Mode.SRC_IN);
        t.setCompoundDrawables(ic, null, null, null);
        t.setCompoundDrawablePadding(Ui.dp(c, 8));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSearch(); }
        });
        return t;
    }

    /** Always visible search row: [SÖK] [Sök serie…] [GRUPPER I SÖK]. */
    private View buildSearchBar() {
        searchBar = Ui.row(c, 0);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(0, Ui.dp(c, 12), 0, 0);
        searchBtn = searchButton();
        searchBar.addView(searchBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48)));
        searchInput = new android.widget.EditText(c);
        searchInput.setHint(Lang.t("Search series…"));
        searchInput.setHintTextColor(Ui.DIM);
        searchInput.setTextColor(Ui.TEXT);
        searchInput.setTextSize(15);
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(Ui.IME_SEARCH);
        searchInput.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 9, Ui.LINE, 1));
        searchInput.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 8));
        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int n) {
                searchHandler.removeCallbacks(searchTask);
                cancelSearch();
                searchHandler.postDelayed(searchTask, 300);
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        // OK on the focused field opens the keyboard.
        searchInput.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSearch(); }
        });
        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                searchHandler.removeCallbacks(searchTask);
                onQuery();
                hideKeyboard();
                return true;
            }
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, Ui.dp(c, 48), 1);
        ilp.leftMargin = Ui.dp(c, 10);
        searchBar.addView(searchInput, ilp);
        searchGroupsBtn = chip(Lang.t("SEARCH IN · ALL GROUPS"));
        searchGroupsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseSearchGroups(); }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48));
        glp.leftMargin = Ui.dp(c, 10);
        searchGroupsBtn.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.addView(searchGroupsBtn, glp);
        return searchBar;
    }

    /** Focus + keyboard are posted so they run after layout (TVs ignore them otherwise). */
    private void openSearch() {
        updateChips();
        searchInput.post(new Runnable() {
            @Override public void run() {
                searchInput.requestFocus();
                searchInput.setSelection(searchInput.getText().length());
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                        c.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    private void hideKeyboard() {
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                c.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
    }

    private void onQuery() {
        String q = searchInput.getText().toString().trim();
        if (q.equals(searchQuery) && !searchStale) return;
        searchStale = false;
        searchQuery = q;
        // Empty query: back to the normal (paged) list.
        loadSeries();
    }

    /** Search group filter: only the view's own categories, kept in memory. */
    private void chooseSearchGroups() {
        GroupPicker.showLocal(c, Lang.t("Groups in the search"), categories, searchGroups,
                new GroupPicker.Picked() {
                    @Override public void done(java.util.Set<String> ids) {
                        searchGroups.clear();
                        searchGroups.addAll(ids);
                        updateChips();
                        if (!searchQuery.isEmpty()) loadSeries();
                        searchGroupsBtn.requestFocus();
                    }
                });
    }

    /** Manual group choice for the normal list (stored, same as Filter → Välj grupper). */
    private void chooseGroups() {
        GroupPicker.show(c, "series", Lang.t("Show groups"), allCategories, new Runnable() {
            @Override public void run() {
                catId = "";
                applyCategoryFilter();
                loadSeries();
                groupsBtn.requestFocus();
            }
        });
    }

    private void updateChips() {
        int n = App.get().store.pickedGroups("series").size();
        String tf = App.get().store.categoryFilter("series");
        boolean textOff = n > 0 && tf != null && !tf.trim().isEmpty();
        // Picked groups win over the text filter: say so on the chip.
        if (groupsBtn != null) styleChip(c, groupsBtn,
                n == 0 ? Lang.t("SHOW GROUPS · ALL")
                        : Lang.t("SHOW GROUPS ") + n + (textOff ? Lang.t(" · WORD FILTER OFF") : ""), n > 0);
        if (searchGroupsBtn != null) {
            String label = searchGroups.isEmpty() ? Lang.t("SEARCH IN · ALL GROUPS") : Lang.t("SEARCH IN · ") + searchGroups.size() + (searchGroups.size() == 1 ? Lang.t(" GROUP") : Lang.t(" GROUPS##in"));
            // A category clicked in the left column narrows the search too.
            String catName = catId.isEmpty() ? "" : categoryName(catId);
            if (!catId.isEmpty()) label = Lang.t("SEARCH IN · ") + (catName.isEmpty() ? catId : catName)
                    .toUpperCase(java.util.Locale.ROOT);
            styleChip(c, searchGroupsBtn, label, !searchGroups.isEmpty() || !catId.isEmpty());
        }
        if (searchBtn != null) styleChip(c, searchBtn, searchQuery.isEmpty()
                ? Lang.t("SEARCH") : Lang.t("SEARCH: ") + searchQuery, !searchQuery.isEmpty());
    }

    private void startSearchPaint() {
        searchHandler.removeCallbacks(searchPaint);
        searching = true;
        searchPaint.run();
    }

    private void stopSearchPaint() {
        searching = false;
        searchHandler.removeCallbacks(searchPaint);
    }

    /** A new keystroke stops the running search at once (cancelled() turns true). */
    private void cancelSearch() {
        if (!searching) return;
        ++loadToken;
        stopSearchPaint();
        loadingMore = false;
        searchStale = true;
        searchDone = 0;
        searchTotal = 0;
        status.setText(Lang.t("Searching series…"));
    }

    private void runSearch() {
        final Source s = App.get().source;
        if (s == null) return;
        final String q = searchQuery;
        final boolean again = searchAgain;
        searchAgain = false;
        final int token = ++loadToken;
        // Effective group filter: search groups, intersected with the clicked category.
        final java.util.Set<String> groups = new java.util.HashSet<>(searchGroups);
        if (!catId.isEmpty()) {
            if (groups.isEmpty()) groups.add(catId);
            else groups.retainAll(java.util.Collections.singleton(catId));
        }
        else if (groups.isEmpty() && chips.active()) {
            for (Models.Category cat : categories) if (!cat.id.isEmpty()) groups.add(cat.id);
        }
        final boolean narrowed = !searchGroups.isEmpty() || !catId.isEmpty() || chips.active();
        hasMore = false;
        loadingMore = true;
        updateChips();
        if (loader != null) { loader.stop(null); loader = null; }
        searchDone = 0;
        searchTotal = 0;
        startSearchPaint();
        final boolean[] catalogLoading = new boolean[1];
        final boolean[] widened = new boolean[1];
        final Source.SearchProgress progress = new Source.SearchProgress() {
            @Override public void onProgress(int done, int total) {
                if (token != loadToken) return;
                searchDone = done;
                searchTotal = total;
            }
            @Override public boolean cancelled() { return token != loadToken; }
            @Override public void onCatalogLoading() { catalogLoading[0] = true; }
        };
        App.get().bg(new App.Job<List<Models.Series>>() {
            @Override public List<Models.Series> run() throws Exception {
                List<Models.Series> hits = narrowed && groups.isEmpty() ? new ArrayList<Models.Series>()
                        : new ArrayList<>(s.searchSeries(q, SEARCH_LIMIT, narrowed ? groups : null, progress));
                if (!narrowed || !hits.isEmpty() || catalogLoading[0]) return hits;
                // Nothing in the chosen groups: show where the title is instead of a dead end.
                widened[0] = true;
                return new ArrayList<>(s.searchSeries(q, SEARCH_LIMIT, null, progress));
            }
        }, new App.Done<List<Models.Series>>() {
            @Override public void done(List<Models.Series> value, Exception e) {
                // A newer query (or the normal list) has taken over.
                if (token != loadToken) return;
                loadingMore = false;
                stopSearchPaint();
                if (loader != null) { loader.stop(null); loader = null; }
                if (e != null) { status.setText(Util.netError(e)); return; }
                java.util.Map<String, String> hiddenCats = App.get().store.hidden("cat");
                java.util.Set<String> hiddenSeries = App.get().store.hidden("series").keySet();
                series.clear();
                if (value != null) {
                    for (Models.Series m : value) {
                        if (hiddenSeries.contains(m.id)) continue;
                        // Group filter of the search only (does not touch the normal list).
                        if (narrowed && !widened[0] && !groups.contains(m.group)) continue;
                        String cat = categoryName(m.group);
                        if (hiddenCats.containsKey(m.group)) continue;
                        if (!cat.isEmpty() && hiddenCats.containsKey(cat)) continue;
                        if (blocked.contains(m.group)) continue;
                        series.add(m);
                    }
                }
                VodFilter.sortSeries(series, chips.sort());
                String catName = catId.isEmpty() ? "" : categoryName(catId);
                if (widened[0] && !series.isEmpty()) {
                    status.setText(Lang.t("Nothing in the selected groups – ") + series.size() + (series.size() == 1 ? Lang.t(" result") : Lang.n(series.size(), " results")) + Lang.t(" in others"));
                } else status.setText(series.size() + (series.size() == 1 ? Lang.t(" result") : Lang.n(series.size(), " results")) + Lang.t(" for \"") + q + "\""
                        + (searchGroups.isEmpty() ? "" : "  ·  " + searchGroups.size()
                        + (searchGroups.size() == 1 ? Lang.t(" group") : Lang.n(searchGroups.size(), " groups")))
                        + (catId.isEmpty() ? "" : Lang.t("  ·  group: ") + (catName.isEmpty() ? catId : catName))
                        + (catalogLoading[0] ? Lang.t("\nThe list is loading, searching again shortly.") : ""));
                if (catalogLoading[0]) searchHandler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (token == loadToken && root.isShown() && q.equals(searchQuery)) { searchAgain = true; runSearch(); }
                    }
                }, 3000);
                if (seriesAdapter == null) {
                    seriesAdapter = new SeriesAdapter();
                    grid.setAdapter(seriesAdapter);
                    grid.addItemDecoration(new Space(10, 12));
                } else {
                    seriesAdapter.notifyDataSetChanged();
                }
                if (!again) grid.scrollToPosition(0);
                // Focus stays in the search field while typing; only an opened folder moves it.
                folders.onLoaded(!series.isEmpty());
            }
        });
    }


    private void loadMore() {
        if (loadingMore || !hasMore) return;
        loadingMore = true;
        loadPage(false);
    }

    /** Fill the viewport when filtering leaves the first page shorter than the screen. */
    private void maybeLoadMore() {
        if (loadingMore || !hasMore || seriesAdapter == null) return;
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (lm == null) return;
        int last = ((androidx.recyclerview.widget.LinearLayoutManager) lm)
                .findLastVisibleItemPosition();
        if (last >= seriesAdapter.getItemCount() - AHEAD) loadMore();
    }

    /**
     * Category ids the grid is limited to, or null for "everything".
     * Narrowing happens in the database, so a filter never has to page through
     * the whole catalogue to find the few matching rows.
     */
    private java.util.List<String> wantedCategories() {
        if (!catId.isEmpty()) return java.util.Collections.singletonList(catId);
        java.util.Set<String> picked = App.get().store.pickedGroups("series");
        String filter = App.get().store.categoryFilter("series");
        boolean text = filter != null && !filter.trim().isEmpty();
        java.util.Set<String> want = picked.isEmpty() ? null
                : new java.util.LinkedHashSet<String>(picked);
        // Manually picked groups win over the text filter: the user chose them
        // one by one, so a text filter (e.g. "SE") must not hide them again.
        // This is how a group outside the text filter can still be shown.
        if (text && picked.isEmpty()) {
            // No category list yet: do not turn an unknown list into "no results".
            if (allCategories.size() <= 1) return null;
            java.util.Set<String> ids = new java.util.LinkedHashSet<>();
            for (Models.Category cat : allCategories) {
                if (cat.id == null || cat.id.isEmpty()) continue;
                if (Util.matchesCategoryFilter(cat.name, filter)) ids.add(cat.id);
            }
            if (want == null) want = ids;
            else want.retainAll(ids);
        }
        if (chips.active() && allCategories.size() > 1) {
            java.util.Set<String> ids = new java.util.LinkedHashSet<>();
            for (Models.Category cat : allCategories) {
                if (!cat.id.isEmpty() && (want == null || want.contains(cat.id)) && chips.matches(cat.name)) ids.add(cat.id);
            }
            want = ids;
        }
        if (want == null) return null;
        // SQLite has a limit on bound parameters; fall back to client-side
        // filtering for absurdly large selections.
        if (want.size() > 400) return null;
        return new java.util.ArrayList<>(want);
    }

    private void loadPage(final boolean initial) {
        final Source s = App.get().source;
        if (s == null) return;
        final java.util.List<String> wanted = wantedCategories();
        if (wanted != null && wanted.isEmpty()) {
            series.clear();
            loadingMore = false;
            hasMore = false;
            if (loader != null) { loader.stop(null); loader = null; }
            ++loadToken; // stale answers must not overwrite the empty state
            if (seriesAdapter != null) seriesAdapter.notifyDataSetChanged();
            status.setText(Lang.t("0 series  ·  no groups match the filter"));
            folders.onLoaded(false);
            return;
        }
        final int token = ++loadToken;
        final long at = lastRow;   // sorted lists: number of rows read
        final int sort = chips.sort();
        loadingMore = true;
        if (initial) {
            if (loader != null) loader.stop(null);
            loader = Loader.start(c, status, Lang.t("Loading series"), "series", "series");
        }
        App.get().bg(new App.Job<List<Models.Series>>() {
            @Override public List<Models.Series> run() throws Exception {
                return sort == VodFilter.DEFAULT ? s.seriesPageAfter(wanted, at, PAGE)
                        : s.seriesSorted(wanted, sort, PAGE, (int) at);
            }
        }, new App.Done<List<Models.Series>>() {
            @Override public void done(List<Models.Series> value, Exception e) {
                if (token != loadToken) return;
                loadingMore = false;
                stopSearchPaint();
                if (loader != null) { loader.stop(null); loader = null; }
                if (e != null) { status.setText(Util.netError(e)); return; }
                java.util.Map<String, String> hiddenCats = App.get().store.hidden("cat");
                java.util.Set<String> hiddenSeries = App.get().store.hidden("series").keySet();
                String filter = App.get().store.categoryFilter("series");
                boolean textFilter = filter != null && !filter.trim().isEmpty();
                java.util.Set<String> pickedGroups = App.get().store.pickedGroups("series");
                // The text filter is resolved against the category list and then
                // matched by category ID. A name that cannot be resolved no longer
                // hides every series, which used to empty the grid completely.
                java.util.Set<String> filterIds = new java.util.HashSet<>();
                // Picked groups win over the text filter (see wantedCategories()).
                if (!pickedGroups.isEmpty()) textFilter = false;
                if (textFilter) {
                    for (Models.Category cat : allCategories) {
                        if (cat.id == null || cat.id.isEmpty()) continue;
                        if (Util.matchesCategoryFilter(cat.name, filter)) filterIds.add(cat.id);
                    }
                }
                int received = value == null ? 0 : value.size();
                int before = series.size();
                if (value != null) {
                    for (Models.Series one : value) {
                        if (hiddenSeries.contains(one.id)) continue;
                        if (!catId.isEmpty() && !catId.equals(one.group)) continue;
                        String cat = categoryName(one.group);
                        if (hiddenCats.containsKey(one.group)) continue;
                        if (!cat.isEmpty() && hiddenCats.containsKey(cat)) continue;
                        if (!pickedGroups.isEmpty() && !pickedGroups.contains(one.group)) continue;
                        if (textFilter) {
                            boolean ok = filterIds.contains(one.group)
                                    || (!cat.isEmpty()
                                    && Util.matchesCategoryFilter(cat, filter));
                            if (!ok) continue;
                        }
                        if (blocked.contains(one.group)) continue;
                        if (!chips.matches(cat)) continue;
                        series.add(one);
                    }
                }
                if (sort != VodFilter.DEFAULT) lastRow = at + received;
                else if (value != null && !value.isEmpty()) lastRow = value.get(value.size() - 1).row;
                hasMore = received == PAGE;
                String suffix;
                if (!series.isEmpty()) suffix = hasMore ? Lang.t("  ·  more…") : "";
                else if (!filter.trim().isEmpty()) suffix = Lang.t("  ·  filter: ") + filter;
                else suffix = Lang.t("  ·  nothing to show");
                if (!pickedGroups.isEmpty() && filter != null && !filter.trim().isEmpty()) {
                    // Make the "picked groups win" rule visible.
                    suffix += "  ·  " + pickedGroups.size()
                            + (pickedGroups.size() == 1 ? Lang.t(" selected group") : Lang.n(pickedGroups.size(), " selected groups"))
                            + Lang.t(" · the word filter is not used");
                }
                status.setText(series.size() + (series.size() == 1 ? Lang.t(" series##one") : Lang.n(series.size(), " series")) + suffix);
                if (seriesAdapter == null) {
                    seriesAdapter = new SeriesAdapter();
                    grid.setAdapter(seriesAdapter);
                    grid.addItemDecoration(new Space(10, 12));
                } else if (initial || series.size() == before) {
                    seriesAdapter.notifyDataSetChanged();
                } else {
                    // Only the appended rows need binding while paging.
                    seriesAdapter.notifyItemRangeInserted(before, series.size() - before);
                }
                grid.post(new Runnable() {
                    @Override public void run() {
                        if (initial) folders.onLoaded(!series.isEmpty());
                        maybeLoadMore();
                    }
                });
            }
        });
    }

    /** Late async answers (info, similar) may only refresh an open panel, never reopen it after BACK. */
    private boolean panelOpen() { return rightWrap.getVisibility() == View.VISIBLE; }

    /** Closes the full-screen panel and hands focus back to the poster it came from. */
    private void closePanel() {
        detailHandler.removeCallbacksAndMessages(null);
        infoHandler.removeCallbacksAndMessages(null);
        openFocusPending = false;
        // Focus the poster before the panel disappears, otherwise Android
        // gives it to the first view (nav "Hem").
        if (rightWrap.hasFocus() || rightWrap.getVisibility() == View.VISIBLE) focusSelectedPoster();
        rightWrap.setVisibility(View.GONE);
    }

    private void focusSelectedPoster() {
        int pos = -1;
        if (selected != null) {
            for (int i = 0; i < series.size(); i++) {
                Models.Series one = series.get(i);
                if (one == selected || (selected.id != null && selected.id.equals(one.id))) {
                    pos = i; break;
                }
            }
        }
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        View v = pos >= 0 && lm != null ? lm.findViewByPosition(pos) : null;
        if (v == null && pos >= 0 && lm != null) {
            // Poster scrolled out of the recycled window: bring it back first,
            // then focus it after layout (retry a few times). Only when the
            // attempts are exhausted does the first visible row get focus.
            lm.scrollToPosition(pos);
            focusAfterLayout(pos);
            return;
        }
        if (v == null && grid.getChildCount() > 0) v = grid.getChildAt(0);
        if (v != null) v.requestFocus();
    }

    /** Focuses poster at {@code pos} after layout, retrying a few times before giving up. */
    private void focusAfterLayout(final int pos) {
        grid.postDelayed(new Runnable() {
            int attempts;
            @Override public void run() {
                View w = grid.getLayoutManager().findViewByPosition(pos);
                if (w != null) { w.requestFocus(); return; }
                if (++attempts < 6) grid.postDelayed(this, 80);
                else if (grid.getChildCount() > 0) grid.getChildAt(0).requestFocus();
            }
        }, 80);
    }

    private void placeholder() {
        if (rightWrap.hasFocus()) closePanel();
        rightWrap.setVisibility(View.GONE);
        detail.removeAllViews();
        detail.addView(Ui.text(c, Lang.t("SERIES"), 11, Ui.DIM, true));
        TextView t = Ui.text(c, Lang.t("Choose a series"), 24, Ui.TEXT, true);
        t.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 6));
        detail.addView(t);
        detail.addView(Ui.text(c, Lang.t("Seasons and episodes appear here."), 14, Ui.DIM, false));
    }

    private final java.util.Map<String, Models.Series> seriesInfoCache = new java.util.HashMap<>();
    private String seriesInfoLoading = "";

    private void showDetail(final Models.Series s) {
        showDetail(s, 0);
    }

    /** Waiting time before get_series_info is requested for a row that focus only passes. */
    private static final int INFO_DEBOUNCE_MS = 500;
    private final android.os.Handler infoHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean infoInFlight;
    private String pendingInfoId;

    /** At most one get_series_info at a time; the newest wanted id waits its turn. */
    private void requestInfo(final String wantedId) {
        // Focus moved on, or the panel is closed: nothing to fetch.
        if (selected == null || !wantedId.equals(selected.id)) return;
        if (rightWrap.getVisibility() != View.VISIBLE) return;
        if (seriesInfoCache.containsKey(wantedId) || wantedId.equals(seriesInfoLoading)) return;
        if (infoInFlight) { pendingInfoId = wantedId; return; }
        infoInFlight = true;
        seriesInfoLoading = wantedId;
        App.get().bg(new App.Job<Models.Series>() {
            @Override public Models.Series run() throws Exception {
                Source src = App.get().source;
                return src == null ? null : src.seriesInfo(wantedId);
            }
        }, new App.Done<Models.Series>() {
            @Override public void done(Models.Series value, Exception e) {
                infoInFlight = false;
                seriesInfoLoading = "";   // a failed request may be tried again
                if (value != null) {
                    seriesInfoCache.put(wantedId, value);
                    if (panelOpen() && selected != null && wantedId.equals(selected.id)) showDetail(selected);
                }
                String next = pendingInfoId;
                pendingInfoId = null;
                if (next != null) requestInfo(next);
            }
        });
    }

    /** An episode was started from the open page. */
    private boolean played;
    private FlowRow actions;

    /** Back from the player: the page follows along to the episode that was reached. */
    private void showLastEpisode() {
        Models.Episode ep = lastEpisode();
        if (ep == null) return;
        season = ep.season;
        showDetail(selected);
        final String tag = "ep:" + ep.season + ":" + ep.episode;
        detail.post(new Runnable() {
            @Override public void run() {
                View row = detail.findViewWithTag(tag);
                if (row == null) return;
                row.requestFocus();
                row.requestRectangleOnScreen(new android.graphics.Rect(0, 0, row.getWidth(), row.getHeight()), true);
            }
        });
    }

    /** Where the viewer is in the chosen series, null when it is new. */
    private Models.Episode lastEpisode() {
        return selected == null ? null : Models.episode(seasons, App.get().store.lastEpisode(selected.id));
    }

    /** Season to show: when opened the one being watched, then the kept one if this series still has it, else the first. */
    private int pickSeason(int keep) {
        Models.Episode last = keep < 0 || openFocusPending ? lastEpisode() : null;
        if (last != null) return last.season;
        for (Models.Season sn : seasons) if (sn.number == keep) return keep;
        return seasons.get(0).number;
    }

    /** Keeps focus inside the panel while its children are replaced. */
    private static void parkFocus(ViewGroup g) {
        g.setFocusable(true);
        g.requestFocus();
    }

    /** Gives focus back to the control with the same role after a rebuild. */
    private void restoreDetailFocus(Object role) {
        if (!detail.isFocused()) { detail.setFocusable(false); return; }
        View t = role == null ? null : detail.findViewWithTag(role);
        if (t == null) t = detail.findViewWithTag("season:" + season);
        if (t == null) t = detail.findViewWithTag("fav");
        if (t != null) t.requestFocus();
        if (!detail.isFocused()) detail.setFocusable(false);
    }

    private void showDetail(final Models.Series s, int infoDelayMs) {
        // Same series again (info arrived, ★, season chip): keep the chosen season
        // and the focused control instead of jumping back to season 1 / nav "Hem".
        final boolean same = selected != null && selected.id != null && selected.id.equals(s.id);
        final int keepSeason = same ? season : -1;
        Object role = null;
        if (detail.hasFocus()) {
            View f = detail.findFocus();
            role = f != null && f.getTag() != null ? f.getTag() : "fav";
            parkFocus(detail);
        }
        final Object focusRole = role;
        selected = s;
        Models.Series info = seriesInfoCache.get(s.id);
        if (info == null && s.id != null && !s.id.equals(seriesInfoLoading)) {
            infoHandler.removeCallbacksAndMessages(null);
            final String wantedId = s.id;
            if (infoDelayMs <= 0) {
                // rightWrap becomes visible a few lines below; defer the check by posting.
                rightWrap.setVisibility(View.VISIBLE);
                requestInfo(wantedId);
            } else {
                infoHandler.postDelayed(new Runnable() {
                    @Override public void run() { requestInfo(wantedId); }
                }, infoDelayMs);
            }
        }
        seasons.clear();
        season = same ? keepSeason : 1;
        rightWrap.setVisibility(View.VISIBLE);
        detail.removeAllViews();

        String backdrop = info == null ? "" : info.backdrop;
        Images.load(backdropView, backdrop != null && !backdrop.isEmpty() ? backdrop
                : (s.poster == null ? "" : s.poster), null);

        // Top: poster on the left, facts + buttons on the right; episodes below.
        LinearLayout top = Ui.row(c, 0);
        top.setGravity(Gravity.TOP);
        detail.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int posterW = Ui.isCompact(c) ? 170 : 210;
        LogoView poster = new LogoView(c, posterW, posterW * 3 / 2, 12);
        top.addView(poster, new LinearLayout.LayoutParams(Ui.dp(c, posterW), Ui.dp(c, posterW * 3 / 2)));
        poster.setImage(s.poster, s.name);
        LinearLayout box = Ui.col(c);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        boxLp.leftMargin = Ui.dp(c, 28);
        top.addView(box, boxLp);

        if (Ui.isTelevision(c)) {
            box.addView(Ui.text(c, Lang.t("SERIES  ·  BACK CLOSES"), 11, Ui.DIM, true));
        } else {
            TextView back = Dialogs.button(c, "‹  " + Lang.t("Back"), false);
            back.setTag("back");
            back.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { closePanel(); }
            });
            box.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 42)));
        }
        TextView name = Ui.text(c, info != null && info.name != null && !info.name.isEmpty()
                ? info.name : s.name, 30, Ui.TEXT, true);
        name.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
        box.addView(name);

        LinearLayout meta = Ui.row(c, 8);
        String rating = info != null && info.rating != null && !info.rating.isEmpty()
                ? info.rating : s.rating;
        if (rating != null && !rating.isEmpty() && !rating.equals("0"))
            meta.addView(Ui.pill(c, "★ " + rating, Ui.WARN));
        if (info != null && info.released != null && info.released.length() >= 4) {
            meta.addView(Ui.pill(c, info.released.substring(0, 4), Ui.DIM));
        }
        if (info != null && info.genre != null && !info.genre.isEmpty()) {
            meta.addView(Ui.pill(c, info.genre.trim(), Ui.accent(c)));
        }
        meta.addView(Ui.pill(c, Lang.t("SERIES"), Ui.accent(c)));
        box.addView(meta);
        if (s.group != null && !s.group.isEmpty()) {
            TextView cat = Ui.text(c, categoryName(s.group), 13, Ui.DIM, false);
            cat.setPadding(0, Ui.dp(c, 8), 0, 0);
            box.addView(cat);
        }

        boolean fav = false;
        try { fav = App.get().store.isFavorite("series", s.id); } catch (Exception ignored) {}
        final TextView favBtn = Dialogs.button(c, fav ? Lang.t("★ Favourite") : Lang.t("☆ Favourite"), false);
        favBtn.setTag("fav");
        favBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { App.get().store.toggleFavorite("series", s.id); } catch (Exception ignored) {}
                showDetail(s);
            }
        });
        actions = new FlowRow(c, 0);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                Ui.dp(c, 160), Ui.dp(c, 46));
        flp.rightMargin = Ui.dp(c, 10);
        actions.addView(favBtn, flp);

        // Always shown: the provider's trailer if any, else a YouTube search
        // (with the chosen season when the series has several).
        final String trailerUrl = info == null ? "" : info.trailer;
        final String trailerName = info != null && info.name != null && !info.name.isEmpty()
                ? info.name : s.name;
        TextView trailerBtn = Dialogs.button(c, "▶ Trailer", false);
        trailerBtn.setTag("trailer");
        trailerBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String q = (trailerName == null ? "" : trailerName)
                        + (seasons.size() > 1 && season > 1 ? Lang.t(" season ") + season : "")
                        + " trailer";
                Trailers.open(c, trailerUrl, q, Lang.t("There is no trailer for this series."));
            }
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 46));
        actions.addView(trailerBtn, tlp);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = Ui.dp(c, 16);
        box.addView(actions, alp);
        if (openFocusPending) {
            // Leave the (now covered) grid at once; episodes take over when loaded.
            favBtn.post(new Runnable() {
                @Override public void run() { if (!rightWrap.hasFocus()) favBtn.requestFocus(); }
            });
        }

        String plotText = info != null && info.plot != null && !info.plot.isEmpty()
                ? info.plot : s.plot;
        if (plotText != null && !plotText.isEmpty()) {
            TextView plot = Ui.text(c, plotText, 15, Ui.TEXT, false);
            plot.setLineSpacing(Ui.dp(c, 3), 1f);
            plot.setPadding(0, Ui.dp(c, 16), 0, 0);
            box.addView(plot);
        }
        if (info != null && info.cast != null && !info.cast.isEmpty()
                && !"null".equals(info.cast)) {
            TextView head = Ui.text(c, Lang.t("CAST"), 11, Ui.DIM, true);
            head.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 2));
            box.addView(head);
            TextView cast = Ui.text(c, info.cast, 13, Ui.DIM, false);
            cast.setMaxLines(4);
            cast.setEllipsize(android.text.TextUtils.TruncateAt.END);
            box.addView(cast);
        }
        if (info != null && info.director != null && !info.director.isEmpty()
                && !"null".equals(info.director)) {
            TextView head = Ui.text(c, Lang.t("DIRECTOR"), 11, Ui.DIM, true);
            head.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 2));
            box.addView(head);
            box.addView(Ui.text(c, info.director, 13, Ui.DIM, false));
        }

        // Also when the episodes are cached: a late answer for another series must not land here.
        final int token = ++seasonToken;
        List<Models.Season> cachedSeasons = seasonCache.get(s.id);
        if (cachedSeasons != null && !cachedSeasons.isEmpty()) {
            seasons.clear();
            seasons.addAll(cachedSeasons);
            season = pickSeason(keepSeason);
            renderSeasons(s);
            restoreDetailFocus(focusRole);
            return;
        }

        final TextView loading = Ui.text(c, Lang.t("Loading episodes…"), 14, Ui.DIM, false);
        loading.setPadding(0, Ui.dp(c, 14), 0, 0);
        detail.addView(loading);

        final Source src = App.get().source;
        restoreDetailFocus(focusRole);   // the ring is visible while the episodes load
        if (src == null) return;
        App.get().bg(new App.Job<List<Models.Season>>() {
            @Override public List<Models.Season> run() throws Exception { return src.seasons(s.id); }
        }, new App.Done<List<Models.Season>>() {
            @Override public void done(List<Models.Season> value, Exception e) {
                if (token != seasonToken) return;
                detail.removeView(loading);
                if (e != null) {
                    detail.addView(Ui.text(c, Lang.t("Could not load the episodes. ") + Util.netError(e),
                            13, Ui.DANGER, false));
                    restoreDetailFocus(focusRole);
                    return;
                }
                seasons.clear();
                if (value != null) seasons.addAll(value);
                seasonCache.put(s.id, new ArrayList<>(seasons));
                if (seasons.isEmpty()) {
                    detail.addView(Ui.text(c, Lang.t("No episodes found."), 13, Ui.DIM, false));
                    restoreDetailFocus(focusRole);
                    return;
                }
                season = pickSeason(keepSeason);
                renderSeasons(s);
                restoreDetailFocus(focusRole);
            }
        });
    }

    private void renderSeasons(final Models.Series s) {
        // remove everything after the poster/meta by rebuilding: easiest is to add at the end
        LinearLayout block = Ui.col(c);
        Ui.pad(block, 0, 24, 0, 0);
        TextView epHead = Ui.text(c, Lang.t("EPISODES"), 11, Ui.DIM, true);
        epHead.setPadding(0, 0, 0, Ui.dp(c, 8));
        block.addView(epHead);

        if (!seasons.isEmpty()) {
            HorizontalScrollView hs = new HorizontalScrollView(c);
            hs.setFocusable(false);   // no ring of its own: the remote would vanish here
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = Ui.row(c, 8);
            hs.addView(chips, new HorizontalScrollView.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            for (final Models.Season sn : seasons) {
                TextView chip = Ui.text(c, Lang.t("Season ") + sn.number, 13,
                        sn.number == season ? 0xFF06121F : Ui.TEXT, true);
                chip.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 8));
                chip.setBackground(sn.number == season
                        ? Ui.ringBg(c, Ui.accent(c), Ui.accent(c), 8, 0)
                        : Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
                Ui.focusable(chip);
                chip.setTag("season:" + sn.number);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        season = sn.number;
                        rebuildDetail(s);
                    }
                });
                chips.addView(chip);
            }
            block.addView(hs);
        }

        Models.Season current = null;
        for (Models.Season sn : seasons) if (sn.number == season) current = sn;
        if (current == null && !seasons.isEmpty()) current = seasons.get(0);

        final Models.Episode last = lastEpisode();
        View firstEpisode = null;
        if (last != null) {
            TextView go = Dialogs.button(c, "▶  " + Lang.t("Continue") + " S" + last.season + " E" + last.episode, true);
            go.setTag("resume");
            go.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { playEpisode(s, last); }
            });
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 46));
            glp.rightMargin = Ui.dp(c, 10);
            actions.addView(go, 0, glp);
            firstEpisode = go;
        }
        if (current != null) {
            for (int i = 0; i < current.episodes.size(); i++) {
                final Models.Episode ep = current.episodes.get(i);
                TextView row = Ui.text(c, (ep == last ? "▶  " : "") + "S" + ep.season + " E" + ep.episode
                                + (ep.title == null || ep.title.isEmpty() ? "" : "   " + ep.title),
                        14, ep == last ? Ui.accent(c) : Ui.TEXT, ep == last);
                row.setSingleLine(true);
                row.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.setPadding(Ui.dp(c, 12), Ui.dp(c, 11), Ui.dp(c, 12), Ui.dp(c, 11));
                row.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
                Ui.focusable(row);
                row.setTag("ep:" + ep.season + ":" + ep.episode);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { playEpisode(s, ep); }
                });
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = Ui.dp(c, 5);
                block.addView(row, rlp);
                if (firstEpisode == null) firstEpisode = row;
            }
        }
        detail.addView(block);
        if (openFocusPending) {
            openFocusPending = false;
            final View firstEp = firstEpisode;
            final View chip = detail.findViewWithTag("season:" + season);
            detail.post(new Runnable() {
                @Override public void run() {
                    // Only move on from the starting point (★), never from a control the user chose.
                    View f = detail.findFocus();
                    if (f != null && !"fav".equals(f.getTag())) return;
                    View t = firstEp != null ? firstEp : chip;
                    if (t != null) t.requestFocus();
                }
            });
        }
    }

    private void rebuildDetail(Models.Series s) {
        showDetail(s);
    }

    private void playEpisode(Models.Series s, Models.Episode ep) {
        played = true;
        Openers.playEpisode(c, s, ep);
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

    private void applyParental() {
        boolean on = App.get().store.parentalEnabled();
        java.util.Set<String> hide = new java.util.HashSet<>();
        allCategories.clear();
        allCategories.add(new Models.Category("", Lang.t("All series")));
        for (Models.Category cat : sourceCategories) {
            if (!on || !Util.isAdult(cat.name)) allCategories.add(cat);
            else { hide.add(cat.id); hide.add(cat.name); }
        }
        blocked = hide;
        rebuildCategoryNames();
    }

    private void applyCategoryFilter() {
        applyParental();
        categories.clear();
        java.util.Set<String> picked = App.get().store.pickedGroups("series");
        if (filterBtn != null) {
            String textFilter = App.get().store.categoryFilter("series");
            boolean text = textFilter != null && !textFilter.trim().isEmpty();
            filterBtn.setText(text || !picked.isEmpty() ? Lang.t("FILTER") + " •" : Lang.t("FILTER"));
            filterBtn.setTextColor(text || !picked.isEmpty() ? 0xFF06121F : Ui.accent(c));
            filterBtn.setBackground(text || !picked.isEmpty()
                    ? Ui.ringBg(c, Ui.accent(c), Ui.accent(c), 6, 0)
                    : Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 6, 0, 0));
        }
        // Hoisted: hidden() returns a fresh copy per call.
        java.util.Map<String, String> hiddenCats = App.get().store.hidden("cat");
        String seriesFilter = App.get().store.categoryFilter("series");
        for (Models.Category cat : allCategories) {
            if (cat.id.isEmpty()) { categories.add(cat); continue; }
            if (hiddenCats.containsKey(cat.id) || hiddenCats.containsKey(cat.name)) continue;
            if (!picked.isEmpty() && !picked.contains(cat.id)) continue;
            // Manually picked groups win over the text filter (see wantedCategories()).
            if (picked.isEmpty() && !Util.matchesCategoryFilter(cat.name, seriesFilter)) continue;
            categories.add(cat);
        }
        List<Models.Category> kept = chips.filter(categories);
        categories.clear();
        categories.addAll(kept);
        lands.set(categories);
        updateChips();
        if (!catId.isEmpty()) {
            boolean visible = false;
            for (Models.Category cat : categories) if (cat.id.equals(catId)) visible = true;
            if (!visible) catId = "";
        }
        if (catAdapter != null) catAdapter.notifyDataSetChanged();
    }

    private void editCategoryFilter() {
        Dialogs.choose(c, Lang.t("Filter"), new String[]{
                Lang.t("Choose groups…"),
                Lang.t("Only show groups with the words…"),
                Lang.t("Show all groups")
        }, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index == 0) {
                    GroupPicker.show(c, "series", Lang.t("Groups"), allCategories,
                            new Runnable() {
                                @Override public void run() {
                                    catId = "";
                                    applyCategoryFilter();
                                    loadSeries();
                                }
                            });
                } else if (index == 1) {
                    editTextFilter();
                } else {
                    App.get().store.setPickedGroups("series",
                            new java.util.HashSet<String>());
                    catId = "";
                    applyCategoryFilter();
                    loadSeries();
                }
            }
        });
    }

    private void editTextFilter() {
        Dialogs.promptOptional(c, Lang.t("Only show groups with the words"), Lang.t("US, SE, UK  (empty = show all)"),
                App.get().store.categoryFilter("series"), false, new Dialogs.TextOk() {
                    @Override public void ok(String value) {
                        App.get().store.setCategoryFilter("series", value);
                        lastFilter = App.get().store.categoryFilter("series");
                        applyCategoryFilter();
                        loadSeries();
                    }
                });
    }

    private void confirmHideCategory(final Models.Category cat) {
        if (cat.id.isEmpty()) return;
        Dialogs.confirm(c, Lang.t("Hide group"),
                cat.name + Lang.t(" will be removed from the lists. You can show it again in Settings → Filters and lock."),
                new Runnable() {
                    @Override public void run() {
                        App.get().store.hide("cat", cat.id.isEmpty() ? cat.name : cat.id, cat.name);
                        lastHidden = -1;
                        detailHandler.removeCallbacksAndMessages(null);
                        if (selected != null && cat.id.equals(selected.group)) placeholder();
                        applyCategoryFilter();
                        loadSeries();
                    }
                });
    }

    private void confirmHideSeries(final Models.Series one) {
        Dialogs.confirm(c, Lang.t("Hide series"), one.name + Lang.t(" will be removed from the list."), new Runnable() {
            @Override public void run() {
                App.get().store.hide("series", one.id, one.name);
                lastHidden = -1;
                detailHandler.removeCallbacksAndMessages(null);
                if (selected == one) placeholder();
                loadSeries();
            }
        });
    }

    /* ---------------- adapters ---------------- */

    private class CatAdapter extends RecyclerView.Adapter<CatAdapter.H> {
        class H extends RecyclerView.ViewHolder {
            final LinearLayout box;
            final TextView label;
            H(LinearLayout v) { super(v); box = v; label = (TextView) v.getChildAt(0); }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout box = Ui.col(c);
            Ui.pad(box, 12, 9, 12, 9);
            box.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 9, 0, 0));
            TextView label = Ui.text(c, "", 14, Ui.DIM, false);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            box.addView(label);
            Ui.focusable(box);
            final H holder = new H(box);
            Ui.pressIndexed(box, holder, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < lands.rows.size()) folders.activate(pos);
                }
            }, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < lands.rows.size() && lands.at(pos) == null) confirmHideCategory(lands.rows.get(pos));
                }
            });
            return holder;
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Models.Category cat = lands.rows.get(position);
            com.npiptv.app.data.VodFilter.Folder land = lands.at(position);
            boolean open = land != null && lands.isOpen(land);
            boolean on = cat.id.equals(catId) || land != null && !open && land.id.equals(lands.landOf(catId));
            holder.label.setText(land == null ? cat.name : (open ? "▾  " : "▸  ") + cat.name + "  ·  " + land.cats.size());
            holder.label.setPadding(Ui.dp(c, lands.landOf(cat.id).isEmpty() ? 0 : 16), 0, 0, 0);
            holder.label.setTextColor(on || land != null ? Ui.TEXT : Ui.DIM);
            holder.box.setBackground(on
                    ? Ui.ringBg(c, Ui.alpha(Ui.accent(c), 0x33), Ui.CARD_FOCUS, 9, Ui.accent(c))
                    : Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 9, 0, 0));
        }

        @Override public int getItemCount() { return lands.rows.size(); }
    }

    private class SeriesAdapter extends RecyclerView.Adapter<SeriesAdapter.H> {
        class H extends RecyclerView.ViewHolder {
            final LinearLayout box;
            final LogoView poster;
            final TextView name, rating;
            H(LinearLayout v) {
                super(v);
                box = v;
                poster = (LogoView) v.getChildAt(0);
                LinearLayout meta = (LinearLayout) v.getChildAt(1);
                name = (TextView) meta.getChildAt(0);
                rating = (TextView) meta.getChildAt(1);
            }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout box = Ui.col(c);
            box.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD, 12, 0, 0));
            Ui.pad(box, 6, 6, 6, 8);
            LogoView poster = new LogoView(c, 0, 170, 9);
            box.addView(poster, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 170)));
            LinearLayout meta = Ui.col(c);
            Ui.pad(meta, 4, 6, 4, 0);
            TextView name = Ui.text(c, "", 12, Ui.TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView rating = Ui.text(c, "", 10, Ui.DIM, false);
            rating.setSingleLine(true);
            meta.addView(name);
            meta.addView(rating);
            box.addView(meta);
            Ui.focusable(box);
            final H holder = new H(box);
            box.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean hasFocus) {
                    v.animate().scaleX(hasFocus ? 1.04f : 1f).scaleY(hasFocus ? 1.04f : 1f)
                            .setDuration(110).start();
                    // The detail view is full screen now: it opens on OK only.
                }
            });
            Ui.pressIndexed(box, holder, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos >= series.size()) return;
                    openFocusPending = true;
                    showDetail(series.get(pos));
                    detailScroll.scrollTo(0, 0);
                }
            }, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < series.size()) confirmHideSeries(series.get(pos));
                }
            });
            return holder;
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Models.Series s = series.get(position);
            holder.poster.setImage(s.poster, s.name);
            holder.name.setText(s.name);
            holder.rating.setText(s.rating == null || s.rating.isEmpty() || s.rating.equals("0")
                    ? Lang.t("SERIES") : "★ " + s.rating);
        }

        @Override public int getItemCount() { return series.size(); }
    }
}
