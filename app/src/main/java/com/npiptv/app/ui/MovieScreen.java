package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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

/** Movie library with category rail, poster grid and detail panel. */
public class MovieScreen implements Screen {
    private final Context c;
    private final FrameLayout root;
    private final PanelFrame rightWrap;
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
    private final List<Models.Movie> movies = new ArrayList<>();

    private CatAdapter catAdapter;
    private FolderNav folders;
    /** What the group list shows: {@link #categories} with the countries folded. */
    private LandRows lands;
    private MovieAdapter movieAdapter;
    private String catId = "";
    private Models.Movie selected;
    /** Poster the full-screen view was opened from (focus returns there on BAKÅT). */
    private Models.Movie origin;
    private volatile int loadToken;
    private boolean first = true;
    /** Keyset cursor: rowid of the last row read (0 = start). */
    private long lastRow;
    private boolean loadingMore, hasMore;
    private static final int PAGE = 60;
    /** The next page is fetched this many posters before the end, so that a held key never has to wait. */
    private static final int AHEAD = 40;
    private final android.os.Handler detailHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    /** The versions behind each poster, by Titles.key; grows page by page. */
    private final java.util.Map<String, List<Models.Movie>> sameFilm = new java.util.HashMap<>();
    /** All groups from the source; {@link #allCategories} is what parental control leaves of them. */
    private final List<Models.Category> sourceCategories = new ArrayList<>();
    /** Ids and names of the groups parental control hides. Replaced, never changed: read from workers too. */
    private volatile java.util.Set<String> blocked = java.util.Collections.emptySet();
    private String lastFilter = "";
    private int lastHidden = -1;

    /* Search inside Filmer: own query + own group filter (never stored). */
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
            status.setText(Lang.t("Searching movies")
                    + (total > 0 ? " " + Loader.thousands(Math.min(done, total)) + " / " + Loader.thousands(total) : "")
                    + "…");
            searchHandler.postDelayed(this, 250);
        }
    };
    private static final int SEARCH_LIMIT = 240;

    public MovieScreen(Context c) {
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
        head.addView(Ui.icon(c, R.drawable.ic_movie, 20, Ui.accent(c)));
        boolean tv = Ui.isTelevision(c);
        head.addView(Ui.text(c, Lang.t("Movies"), 26, Ui.TEXT, true), new LinearLayout.LayoutParams(
                tv ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, tv ? 1 : 0));
        status = Ui.text(c, "", 12, Ui.DIM, false);
        groupsBtn = chip(Lang.t("SHOW GROUPS · ALL"));
        groupsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseGroups(); }
        });
        chips = new VodChips(c, "movies", chip(""), chip(""), new Runnable() {
            @Override public void run() { applyCategoryFilter(); loadMovies(); }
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
                loadMovies();
            }
        });

        // Full-screen detail view on top of the library (opened with OK on a poster).
        rightWrap = new PanelFrame(c);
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
                if (lm == null || movieAdapter == null) return;
                int last = ((androidx.recyclerview.widget.LinearLayoutManager) lm)
                        .findLastVisibleItemPosition();
                if (last >= movieAdapter.getItemCount() - AHEAD) loadMore();
            }
        });
        Busy.placeholders(grid, status);
        placeholder();
    }

    @Override public View view() { return root; }
    @Override public View side() { return cats; }

    @Override public void onResume() {
        if (first) { first = false; loadCategories(); return; }
        String filter = App.get().store.categoryFilter("movies");
        int hidden = App.get().store.hiddenVersion();
        if (!filter.equals(lastFilter) || hidden != lastHidden) {
            lastFilter = filter;
            lastHidden = hidden;
            applyCategoryFilter();
            loadMovies();
        }
        if (panelOpen() && selected != null) showDetail(selected);   // back from the player: new position
    }

    @Override public boolean onBack() {
        // Inside the detail panel BACK still closes the panel first; otherwise
        // the search is unwound first: text, then its group filter, then the bar.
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

    /** Late async answers (info, similar) may only refresh an open panel, never reopen it after BACK. */
    private boolean panelOpen() { return rightWrap.getVisibility() == View.VISIBLE; }

    /** Closes the full-screen panel and hands focus back to the poster it came from. */
    private void closePanel() {
        detailHandler.removeCallbacksAndMessages(null);
        infoHandler.removeCallbacksAndMessages(null);
        // Focus the poster before the panel disappears, otherwise Android
        // gives it to the first view (nav "Hem").
        if (rightWrap.hasFocus() || rightWrap.getVisibility() == View.VISIBLE) focusSelectedPoster();
        rightWrap.setVisibility(View.GONE);
    }

    private void focusSelectedPoster() {
        Models.Movie want = origin != null ? origin : selected;
        int pos = want == null ? -1 : movies.indexOf(want);
        if (pos < 0 && want != null) {
            for (int i = 0; i < movies.size(); i++) {
                if (want.id.equals(movies.get(i).id)) { pos = i; break; }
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
        if (v == null && lm != null && grid.getChildCount() > 0) v = grid.getChildAt(0);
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

    private void loadCategories() {
        final Source s = App.get().source;
        if (s == null) return;
        final Loader catLoader = Loader.start(c, status,
                Lang.t("Loading groups"), "poster", null);
        App.get().bg(new App.Job<List<Models.Category>>() {
            @Override public List<Models.Category> run() throws Exception { return s.movieCategories(); }
        }, new App.Done<List<Models.Category>>() {
            @Override public void done(List<Models.Category> value, Exception e) {
                catLoader.stop(null);
                if (e != null) {
                    first = true;   // the next visit tries again
                    status.setText(Lang.t("Could not load the groups. Open Movies again to retry."));
                    return;
                }
                sourceCategories.clear();
                if (value != null) sourceCategories.addAll(value);
                lastFilter = App.get().store.categoryFilter("movies");
                lastHidden = App.get().store.hiddenVersion();
                applyCategoryFilter();
                if (catAdapter == null) {
                    catAdapter = new CatAdapter();
                    catList.setAdapter(catAdapter);
                    catList.addItemDecoration(new Space(0, 2));
                }
                loadMovies();
            }
        });
    }

    private void loadMovies() {
        // Invalidate in-flight search/page answers so an empty state always wins.
        ++loadToken;
        stopSearchPaint();
        lastRow = 0;
        hasMore = true;
        loadingMore = false;
        if (grid.hasFocus()) folders.focusFolder();   // the focused poster is about to disappear
        movies.clear();
        sameFilm.clear();
        if (movieAdapter != null) movieAdapter.notifyDataSetChanged();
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
        t.setGravity(Gravity.CENTER);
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

    /** Always visible search row: [SÖK] [Sök film…] [GRUPPER I SÖK]. */
    private View buildSearchBar() {
        searchBar = Ui.row(c, 0);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(0, Ui.dp(c, 12), 0, 0);
        searchBtn = searchButton();
        searchBar.addView(searchBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48)));
        searchInput = new android.widget.EditText(c);
        searchInput.setHint(Lang.t("Search movie…"));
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
        loadMovies();
    }

    /** Search group filter: only the view's own categories, kept in memory. */
    private void chooseSearchGroups() {
        GroupPicker.showLocal(c, Lang.t("Groups in the search"), categories, searchGroups,
                new GroupPicker.Picked() {
                    @Override public void done(java.util.Set<String> ids) {
                        searchGroups.clear();
                        searchGroups.addAll(ids);
                        updateChips();
                        if (!searchQuery.isEmpty()) loadMovies();
                        searchGroupsBtn.requestFocus();
                    }
                });
    }

    /** Manual group choice for the normal list (stored, same as Filter → Välj grupper). */
    private void chooseGroups() {
        GroupPicker.show(c, "movies", Lang.t("Show groups"), allCategories, new Runnable() {
            @Override public void run() {
                catId = "";
                applyCategoryFilter();
                loadMovies();
                groupsBtn.requestFocus();
            }
        });
    }

    private void updateChips() {
        int n = App.get().store.pickedGroups("movies").size();
        String tf = App.get().store.categoryFilter("movies");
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
        status.setText(Lang.t("Searching movies…"));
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
        App.get().bg(new App.Job<List<Models.Movie>>() {
            @Override public List<Models.Movie> run() throws Exception {
                List<Models.Movie> hits = narrowed && groups.isEmpty() ? new ArrayList<Models.Movie>()
                        : new ArrayList<>(s.searchMovies(q, SEARCH_LIMIT, narrowed ? groups : null, progress));
                if (!narrowed || !hits.isEmpty() || catalogLoading[0]) return keyed(hits);
                // Nothing in the chosen groups: show where the title is instead of a dead end.
                widened[0] = true;
                return keyed(new ArrayList<>(s.searchMovies(q, SEARCH_LIMIT, null, progress)));
            }
        }, new App.Done<List<Models.Movie>>() {
            @Override public void done(List<Models.Movie> value, Exception e) {
                // A newer query (or the normal list) has taken over.
                if (token != loadToken) return;
                loadingMore = false;
                stopSearchPaint();
                if (loader != null) { loader.stop(null); loader = null; }
                if (e != null) { status.setText(Util.netError(e)); return; }
                java.util.Map<String, String> hiddenCats = App.get().store.hidden("cat");
                java.util.Set<String> hiddenMovies = App.get().store.hidden("movie").keySet();
                movies.clear();
                sameFilm.clear();
                List<Models.Movie> kept = new ArrayList<>();
                if (value != null) {
                    for (Models.Movie m : value) {
                        if (hiddenMovies.contains(m.id)) continue;
                        // Group filter of the search only (does not touch the normal list).
                        if (narrowed && !widened[0] && !groups.contains(m.group)) continue;
                        String cat = categoryName(m.group);
                        if (hiddenCats.containsKey(m.group)) continue;
                        if (!cat.isEmpty() && hiddenCats.containsKey(cat)) continue;
                        if (blocked.contains(m.group)) continue;
                        kept.add(m);
                    }
                }
                VodFilter.sortMovies(kept, chips.sort());
                movies.addAll(com.npiptv.app.data.Titles.unique(kept, sameFilm));
                String catName = catId.isEmpty() ? "" : categoryName(catId);
                if (widened[0] && !movies.isEmpty()) {
                    status.setText(Lang.t("Nothing in the selected groups – ") + movies.size() + (movies.size() == 1 ? Lang.t(" result") : Lang.n(movies.size(), " results")) + Lang.t(" in others"));
                } else status.setText(movies.size() + (movies.size() == 1 ? Lang.t(" result") : Lang.n(movies.size(), " results")) + Lang.t(" for \"") + q + "\""
                        + (searchGroups.isEmpty() ? "" : "  ·  " + searchGroups.size()
                        + (searchGroups.size() == 1 ? Lang.t(" group") : Lang.n(searchGroups.size(), " groups")))
                        + (catId.isEmpty() ? "" : Lang.t("  ·  group: ") + (catName.isEmpty() ? catId : catName))
                        + (catalogLoading[0] ? Lang.t("\nThe list is loading, searching again shortly.") : ""));
                if (catalogLoading[0]) searchHandler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (token == loadToken && root.isShown() && q.equals(searchQuery)) { searchAgain = true; runSearch(); }
                    }
                }, 3000);
                if (movieAdapter == null) {
                    movieAdapter = new MovieAdapter();
                    grid.setAdapter(movieAdapter);
                    grid.addItemDecoration(new Space(10, 12));
                } else {
                    movieAdapter.notifyDataSetChanged();
                }
                if (!again) grid.scrollToPosition(0);
                // Focus stays in the search field while typing; only an opened folder moves it.
                folders.onLoaded(!movies.isEmpty());
            }
        });
    }

    /** Works out the titles on the worker, so that the list only has to compare them. */
    private static List<Models.Movie> keyed(List<Models.Movie> list) {
        if (list != null) for (Models.Movie m : list) com.npiptv.app.data.Titles.key(m);
        return list;
    }

    private void loadMore() {
        if (loadingMore || !hasMore) return;
        loadingMore = true;
        loadPage(false);
    }

    /** Fill the viewport when filtering leaves the first page shorter than the screen. */
    private void maybeLoadMore() {
        if (loadingMore || !hasMore || movieAdapter == null) return;
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (lm == null) return;
        int last = ((androidx.recyclerview.widget.LinearLayoutManager) lm)
                .findLastVisibleItemPosition();
        if (last >= movieAdapter.getItemCount() - AHEAD) loadMore();
    }

    private java.util.List<String> wantedCategories() {
        if (!catId.isEmpty()) return java.util.Collections.singletonList(catId);
        java.util.Set<String> picked = App.get().store.pickedGroups("movies");
        String filter = App.get().store.categoryFilter("movies");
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
            movies.clear();
            loadingMore = false;
            hasMore = false;
            if (loader != null) { loader.stop(null); loader = null; }
            ++loadToken; // stale answers must not overwrite the empty state
            if (movieAdapter != null) movieAdapter.notifyDataSetChanged();
            status.setText(Lang.t("0 movies  ·  no groups match the filter"));
            folders.onLoaded(false);
            return;
        }
        final int token = ++loadToken;
        final long at = lastRow;   // sorted lists: number of rows read
        final int sort = chips.sort();
        loadingMore = true;
        if (initial) {
            if (loader != null) loader.stop(null);
            loader = Loader.start(c, status, Lang.t("Loading movies"), "movies", "movies");
        }
        App.get().bg(new App.Job<List<Models.Movie>>() {
            @Override public List<Models.Movie> run() throws Exception {
                return keyed(sort == VodFilter.DEFAULT ? s.moviesPageAfter(wanted, at, PAGE)
                        : s.moviesSorted(wanted, sort, PAGE, (int) at));
            }
        }, new App.Done<List<Models.Movie>>() {
            @Override public void done(List<Models.Movie> value, Exception e) {
                if (token != loadToken) return;
                loadingMore = false;
                stopSearchPaint();
                if (loader != null) { loader.stop(null); loader = null; }
                if (e != null) { status.setText(Util.netError(e)); return; }
                java.util.Map<String, String> hiddenCats = App.get().store.hidden("cat");
                java.util.Set<String> hiddenMovies = App.get().store.hidden("movie").keySet();
                String filter = App.get().store.categoryFilter("movies");
                boolean textFilter = filter != null && !filter.trim().isEmpty();
                java.util.Set<String> pickedGroups = App.get().store.pickedGroups("movies");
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
                int before = movies.size();
                List<Models.Movie> kept = new ArrayList<>();
                if (value != null) {
                    for (Models.Movie m : value) {
                        if (hiddenMovies.contains(m.id)) continue;
                        if (!catId.isEmpty() && !catId.equals(m.group)) continue;
                        String cat = categoryName(m.group);
                        if (hiddenCats.containsKey(m.group)) continue;
                        if (!cat.isEmpty() && hiddenCats.containsKey(cat)) continue;
                        if (!pickedGroups.isEmpty() && !pickedGroups.contains(m.group)) continue;
                        if (textFilter) {
                            boolean ok = filterIds.contains(m.group)
                                    || (!cat.isEmpty()
                                    && Util.matchesCategoryFilter(cat, filter));
                            if (!ok) continue;
                        }
                        if (blocked.contains(m.group)) continue;
                        if (!chips.matches(cat)) continue;
                        kept.add(m);
                    }
                }
                movies.addAll(com.npiptv.app.data.Titles.unique(kept, sameFilm));
                if (sort != VodFilter.DEFAULT) lastRow = at + received;
                else if (value != null && !value.isEmpty()) lastRow = value.get(value.size() - 1).row;
                hasMore = received == PAGE;
                String suffix;
                if (!movies.isEmpty()) suffix = hasMore ? Lang.t("  ·  more…") : "";
                else if (!filter.trim().isEmpty()) suffix = Lang.t("  ·  filter: ") + filter;
                else suffix = Lang.t("  ·  nothing to show");
                if (!pickedGroups.isEmpty() && filter != null && !filter.trim().isEmpty()) {
                    // Make the "picked groups win" rule visible.
                    suffix += "  ·  " + pickedGroups.size()
                            + (pickedGroups.size() == 1 ? Lang.t(" selected group") : Lang.n(pickedGroups.size(), " selected groups"))
                            + Lang.t(" · the word filter is not used");
                }
                status.setText(movies.size() + (movies.size() == 1 ? Lang.t(" movie") : Lang.n(movies.size(), " movies")) + suffix);
                if (movieAdapter == null) {
                    movieAdapter = new MovieAdapter();
                    grid.setAdapter(movieAdapter);
                    grid.addItemDecoration(new Space(10, 12));
                } else if (initial || movies.size() == before) {
                    movieAdapter.notifyDataSetChanged();
                } else {
                    movieAdapter.notifyItemRangeInserted(before, movies.size() - before);
                }
                grid.post(new Runnable() {
                    @Override public void run() {
                        if (initial) folders.onLoaded(!movies.isEmpty());
                        maybeLoadMore();
                    }
                });
            }
        });
    }

    private void placeholder() {
        if (rightWrap.hasFocus()) closePanel();
        rightWrap.setVisibility(View.GONE);
        detail.removeAllViews();
        detail.addView(Ui.text(c, Lang.t("MOVIE"), 11, Ui.DIM, true));
        TextView t = Ui.text(c, Lang.t("Choose a movie"), 24, Ui.TEXT, true);
        t.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 6));
        detail.addView(t);
        detail.addView(Ui.text(c, Lang.t("Choose a movie to read more and start watching."),
                14, Ui.DIM, false));
    }

    private final java.util.Map<String, Models.Movie> infoCache = new java.util.HashMap<>();
    private final java.util.Map<String, java.util.List<Models.Movie>> similarCache =
            new java.util.HashMap<>();
    private String infoLoadingFor = "";
    /** "Hämtar filminformation…" in the open panel. */
    private TextView infoHint;
    private String similarLoadingFor = "";
    private boolean focusDetailAfterRender;

    /**
     * Netflix-style detail panel: hero image, facts, plot, cast, favourite and
     * a start button. The extra facts come from get_vod_info and are cached per
     * movie so re-opening a title is instant.
     */
    private void showDetail(final Models.Movie m) {
        showDetail(m, 0);
    }

    /** Waiting time before get_vod_info is requested for a row that focus only passes. */
    private static final int INFO_DEBOUNCE_MS = 500;
    private final android.os.Handler infoHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean infoInFlight;
    private String pendingInfoId;

    private void showDetail(final Models.Movie m, int infoDelayMs) {
        if (m == null) return;
        selected = m;
        rightWrap.setVisibility(View.VISIBLE);
        Models.Movie info = infoCache.get(m.id);
        renderDetail(m, info);
        if (info != null) return;
        if (m.id.equals(infoLoadingFor)) return;
        infoHandler.removeCallbacksAndMessages(null);
        final String wantedId = m.id;
        if (infoDelayMs <= 0) requestInfo(wantedId);
        else infoHandler.postDelayed(new Runnable() {
            @Override public void run() { requestInfo(wantedId); }
        }, infoDelayMs);
    }

    /** At most one get_vod_info at a time; the newest wanted id waits its turn. */
    private void requestInfo(final String wantedId) {
        // Focus moved on, or the panel is closed: nothing to fetch.
        if (selected == null || !wantedId.equals(selected.id)) return;
        if (rightWrap.getVisibility() != View.VISIBLE) return;
        if (infoCache.containsKey(wantedId) || wantedId.equals(infoLoadingFor)) return;
        if (infoInFlight) { pendingInfoId = wantedId; return; }
        infoInFlight = true;
        infoLoadingFor = wantedId;
        App.get().bg(new App.Job<Models.Movie>() {
            @Override public Models.Movie run() throws Exception {
                Source s = App.get().source;
                return s == null ? null : s.movieInfo(wantedId);
            }
        }, new App.Done<Models.Movie>() {
            @Override public void done(Models.Movie value, Exception e) {
                infoInFlight = false;
                infoLoadingFor = "";   // a failed request may be tried again
                if (value != null) {
                    infoCache.put(wantedId, value);
                    if (panelOpen() && selected != null && wantedId.equals(selected.id)) showDetail(selected);
                } else if (infoHint != null && selected != null && wantedId.equals(selected.id)) {
                    infoHint.setText(Lang.t("There is no description."));
                }
                String next = pendingInfoId;
                pendingInfoId = null;
                if (next != null) requestInfo(next);
            }
        });
    }

    private void renderDetail(final Models.Movie m, final Models.Movie info) {
        // Remember which control in the panel had focus (tagged by role) so the
        // rebuild does not let Android throw focus out to the nav column.
        Object focusRole = null;
        if (detail.hasFocus()) {
            View f = detail.findFocus();
            focusRole = f != null && f.getTag() != null ? f.getTag() : "play";
            parkFocus(detail);
        }
        renderDetailViews(m, info);
        if (focusRole != null && detail.isFocused()) {
            View target = detail.findViewWithTag(focusRole);
            if (target == null) target = detail.findViewWithTag("play");
            if (target != null) target.requestFocus();
        }
        // Only drop the parking spot once focus has moved on to a real control.
        if (!detail.isFocused()) detail.setFocusable(false);
    }

    /** Keeps focus inside the panel while its children are replaced. */
    private static void parkFocus(ViewGroup g) {
        g.setFocusable(true);
        g.requestFocus();
    }

    private void renderDetailViews(final Models.Movie m, final Models.Movie info) {
        detail.removeAllViews();
        String backdrop = info == null ? "" : info.backdrop;
        Images.load(backdropView, backdrop != null && !backdrop.isEmpty() ? backdrop
                : (m.poster == null ? "" : m.poster), null);

        // Top: poster on the left, facts + buttons on the right.
        LinearLayout top = Ui.row(c, 0);
        top.setGravity(Gravity.TOP);
        detail.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int posterW = Ui.isCompact(c) ? 190 : 230;
        LogoView poster = new LogoView(c, posterW, posterW * 3 / 2, 12);
        top.addView(poster, new LinearLayout.LayoutParams(Ui.dp(c, posterW), Ui.dp(c, posterW * 3 / 2)));
        poster.setImage(m.poster, m.name);
        LinearLayout box = Ui.col(c);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        boxLp.leftMargin = Ui.dp(c, 28);
        top.addView(box, boxLp);

        if (Ui.isTelevision(c)) {
            box.addView(Ui.text(c, Lang.t("MOVIE  ·  BACK CLOSES"), 11, Ui.DIM, true));
        } else {
            TextView back = Dialogs.button(c, "‹  " + Lang.t("Back"), false);
            back.setTag("back");
            back.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { closePanel(); }
            });
            box.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 42)));
        }
        String title = info != null && info.name != null && !info.name.isEmpty()
                ? info.name : m.name;
        TextView name = Ui.text(c, title, 30, Ui.TEXT, true);
        name.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
        box.addView(name);

        LinearLayout meta = Ui.row(c, 8);
        String rating = info != null && info.rating != null && !info.rating.isEmpty()
                ? info.rating : m.rating;
        if (rating != null && !rating.isEmpty() && !rating.equals("0")) {
            meta.addView(Ui.pill(c, "★ " + rating, Ui.WARN));
        }
        String duration = info == null ? "" : info.duration;
        if (duration != null && !duration.isEmpty()) {
            meta.addView(Ui.pill(c, duration, Ui.accent(c)));
        }
        String released = info == null ? "" : info.released;
        if (released != null && !released.isEmpty()) {
            meta.addView(Ui.pill(c, year(released), Ui.DIM));
        }
        String genre = info == null ? "" : info.genre;
        if (genre != null && !genre.isEmpty()) {
            meta.addView(Ui.pill(c, genre.trim(), Ui.accent(c)));
        } else if (m.ext != null && !m.ext.isEmpty()) {
            meta.addView(Ui.pill(c, m.ext.toUpperCase(), Ui.accent(c)));
        }
        box.addView(meta);

        if (m.group != null && !m.group.isEmpty()) {
            TextView cat = Ui.text(c, categoryName(m.group), 13, Ui.DIM, false);
            cat.setPadding(0, Ui.dp(c, 8), 0, 0);
            box.addView(cat);
        }

        Models.Progress prog = null;
        try { prog = App.get().store.progress("vod:" + m.id); } catch (Exception ignored) {}
        if (prog != null && prog.duration > 0 && prog.position > 0) {
            ProgressBar bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgress((int) (prog.position * 1000 / prog.duration));
            bar.setProgressTintList(ColorStateList.valueOf(Ui.accent(c)));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x33FFFFFF));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    Ui.dp(c, 360), Ui.dp(c, 4));
            blp.topMargin = Ui.dp(c, 12);
            box.addView(bar, blp);
            box.addView(Ui.text(c, Util.fmtDuration(prog.position) + " / "
                    + Util.fmtDuration(prog.duration), 11, Ui.DIM, false));
        }

        // One row of buttons: Spela · ★ · Trailer · Från början (left/right on the D-pad).
        FlowRow actions = new FlowRow(c, 0);
        final TextView play = Dialogs.button(c, prog != null && prog.position > 5000 ? Lang.t("Continue") : Lang.t("Play"), true);
        play.setTag("play");
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playMovie(m, true); }
        });
        if (focusDetailAfterRender) {
            focusDetailAfterRender = false;
            play.post(new Runnable() {
                @Override public void run() { play.requestFocus(); }
            });
        }
        actions.addView(play, actionLp(170));

        boolean fav = false;
        try { fav = App.get().store.isFavorite("vod", m.id); } catch (Exception ignored) {}
        TextView star = Dialogs.button(c, fav ? "★" : "☆", false);
        star.setTag("fav");
        star.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { App.get().store.toggleFavorite("vod", m.id); } catch (Exception ignored) {}
                showDetail(m);
            }
        });
        actions.addView(star, actionLp(64));

        // Always shown: the provider's trailer if any, else a YouTube search.
        final String trailerUrl = info == null ? "" : info.trailer;
        String yr = year(info != null && info.released != null && !info.released.isEmpty()
                ? info.released : m.released);
        final String trailerQuery = (m.name == null ? "" : m.name)
                + (yr.length() == 4 ? " " + yr : "") + " trailer";
        TextView trailerBtn = Dialogs.button(c, "▶ Trailer", false);
        trailerBtn.setTag("trailer");
        trailerBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Trailers.open(c, trailerUrl, trailerQuery, Lang.t("There is no trailer for this movie."));
            }
        });
        actions.addView(trailerBtn, actionLp(0));

        TextView playFromStart = Dialogs.button(c, Lang.t("Play from the start"), false);
        playFromStart.setTag("start");
        playFromStart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { playMovie(m, false); }
        });
        actions.addView(playFromStart, actionLp(0));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = Ui.dp(c, 18);
        box.addView(actions, alp);
        addVersions(box, m);

        String plot = info != null && info.plot != null && !info.plot.isEmpty()
                ? info.plot : m.plot;
        if (plot != null && !plot.isEmpty() && !"null".equals(plot)) {
            TextView story = Ui.text(c, plot, 15, Ui.TEXT, false);
            story.setPadding(0, Ui.dp(c, 16), 0, 0);
            story.setLineSpacing(Ui.dp(c, 3), 1f);
            box.addView(story);
        } else if (info == null) {
            TextView loading = Ui.text(c, Lang.t("Loading movie information…"), 13, Ui.DIM, false);
            loading.setPadding(0, Ui.dp(c, 16), 0, 0);
            box.addView(loading);
            infoHint = loading;
        }

        String cast = info == null ? "" : info.cast;
        if (cast != null && !cast.isEmpty() && !"null".equals(cast)) {
            addFact(box, Lang.t("Cast"), cast);
        }
        String director = info == null ? "" : info.director;
        if (director != null && !director.isEmpty() && !"null".equals(director)) {
            addFact(box, Lang.t("Director"), director);
        }

        addSeries(m);
        addSimilar(m);
    }

    /** The other versions of a film and the films in the same series; one entry per Titles.key. */
    private static final class Related {
        List<Models.Movie> versions = new ArrayList<>(), series = new ArrayList<>();
    }

    private static final int RELATED_POOL = 600;
    private final java.util.Map<String, Related> relatedCache = new java.util.HashMap<>();
    private String relatedLoadingFor = "";

    /** Null until the catalogue has answered; the panel is then drawn again. */
    private Related related(final Models.Movie m) {
        final String key = com.npiptv.app.data.Titles.key(m);
        Related known = relatedCache.get(key);
        final Source s = App.get().source;
        if (known != null || s == null || key.equals(relatedLoadingFor)) return known;
        relatedLoadingFor = key;
        final java.util.Set<String> hiddenCats = App.get().store.hidden("cat").keySet();
        final java.util.Set<String> hiddenMovies = App.get().store.hidden("movie").keySet();
        final java.util.Set<String> off = blocked;
        App.get().bg(new App.Job<Related>() {
            @Override public Related run() throws Exception {
                List<Models.Movie> pool = new ArrayList<>();
                for (Models.Movie x : s.searchMovies(com.npiptv.app.data.Titles.query(m), RELATED_POOL, null, null)) {
                    if (!off.contains(x.group) && !hiddenCats.contains(x.group) && !hiddenMovies.contains(x.id)) pool.add(x);
                }
                Related r = new Related();
                r.versions = com.npiptv.app.data.Titles.versions(pool, m);
                r.series = com.npiptv.app.data.Titles.series(pool, m);
                return r;
            }
        }, new App.Done<Related>() {
            @Override public void done(Related value, Exception e) {
                if (key.equals(relatedLoadingFor)) relatedLoadingFor = "";
                relatedCache.put(key, value == null ? new Related() : value);
                if (panelOpen() && selected != null && key.equals(com.npiptv.app.data.Titles.key(selected))) showDetail(selected);
            }
        });
        return null;
    }

    /** One button per version (4K, HD, group…) when the film exists in several. */
    private void addVersions(LinearLayout box, final Models.Movie m) {
        Related r = related(m);
        if (r == null || r.versions.size() < 2) return;
        List<String> names = new ArrayList<>(), groups = new ArrayList<>();
        for (Models.Movie v : r.versions) { names.add(v.name); groups.add(categoryName(v.group)); }
        List<String> labels = com.npiptv.app.data.Titles.labels(names, groups);
        TextView head = Ui.text(c, "VERSION", 11, Ui.DIM, true);
        head.setPadding(0, Ui.dp(c, 14), 0, Ui.dp(c, 6));
        box.addView(head);
        LinearLayout row = Ui.row(c, 8);
        for (int i = 0; i < labels.size(); i++) {
            final Models.Movie v = r.versions.get(i);
            boolean on = v.id.equals(m.id);
            Models.Progress p = App.get().store.progress("vod:" + v.id);
            TextView t = chip("");
            styleChip(c, t, labels.get(i) + (p != null && p.position > 5000 ? Lang.t(" · started") : ""), on);
            t.setTag("ver:" + v.id);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { showDetail(v); }
            });
            row.addView(t);
        }
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(c);
        scroll.setFocusable(false);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row);
        box.addView(scroll);
    }

    private void addSeries(Models.Movie m) {
        Related r = related(m);
        if (r == null || r.series.isEmpty()) return;
        fillCards(posterRow(Lang.t("MOVIES IN THE SAME SERIES")), r.series, "ser:", com.npiptv.app.data.Titles.key(m));
    }

    /** "Dune (2021)" without the provider's marks. */
    private static String plainName(Models.Movie m) {
        String key = com.npiptv.app.data.Titles.key(m), y = key.substring(key.lastIndexOf('|') + 1);
        return com.npiptv.app.data.Titles.title(m.name) + (y.equals("0") ? "" : " (" + y + ")");
    }

    private LinearLayout posterRow(String label) {
        TextView head = Ui.text(c, label, 11, Ui.DIM, true);
        head.setPadding(0, Ui.dp(c, 24), 0, Ui.dp(c, 8));
        detail.addView(head);

        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(c);
        scroll.setFocusable(false);   // no ring of its own: the remote would vanish here
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(c, 10);
        row.setGravity(Gravity.TOP);
        scroll.addView(row, new android.widget.HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 200)));
        detail.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 200)));
        return row;
    }

    private LinearLayout.LayoutParams actionLp(int widthDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                widthDp > 0 ? Ui.dp(c, widthDp) : ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 46));
        lp.rightMargin = Ui.dp(c, 10);
        return lp;
    }

    /**
     * "Liknande filmer" straight from the provider's own catalogue: same
     * category, ranked by shared words in the title (franchises first), then
     * rating. Cached per movie.
     */
    private void addSimilar(final Models.Movie m) {
        final LinearLayout row = posterRow(Lang.t("SIMILAR MOVIES"));
        java.util.List<Models.Movie> cached = similarCache.get(m.id);
        if (cached != null) {
            fillSimilar(row, cached);
            return;
        }
        row.addView(Ui.text(c, Lang.t("Fetching…"), 12, Ui.DIM, false));
        if (m.id.equals(similarLoadingFor)) return;
        similarLoadingFor = m.id;
        final String wantedId = m.id;
        final String name = m.name;
        final String group = m.group;
        App.get().bg(new App.Job<java.util.List<Models.Movie>>() {
            @Override public java.util.List<Models.Movie> run() {
                return computeSimilar(com.npiptv.app.data.Titles.key(m), wantedId, name, group);
            }
        }, new App.Done<java.util.List<Models.Movie>>() {
            @Override public void done(java.util.List<Models.Movie> value, Exception e) {
                java.util.List<Models.Movie> list = value == null
                        ? new ArrayList<Models.Movie>() : value;
                similarCache.put(wantedId, list);
                if (panelOpen() && selected != null && wantedId.equals(selected.id)) showDetail(selected);
            }
        });
    }

    private void fillSimilar(LinearLayout row, java.util.List<Models.Movie> list) {
        if (list == null || list.isEmpty()) {
            row.addView(Ui.text(c, Lang.t("No similar movies found."), 12, Ui.DIM, false));
            return;
        }
        List<Models.Movie> rest = new ArrayList<>(list);
        Related r = selected == null ? null : relatedCache.get(com.npiptv.app.data.Titles.key(selected));
        if (r != null) for (Models.Movie part : r.series) {   // already in the row above
            for (int i = rest.size() - 1; i >= 0; i--) {
                if (com.npiptv.app.data.Titles.key(rest.get(i)).equals(com.npiptv.app.data.Titles.key(part))) rest.remove(i);
            }
        }
        fillCards(row, rest, "sim:", "");
    }

    /** @param current Titles.key of the film to mark, "" = none. */
    private void fillCards(LinearLayout row, java.util.List<Models.Movie> list, String tag, String current) {
        for (final Models.Movie sm : list) {
            boolean on = com.npiptv.app.data.Titles.key(sm).equals(current);
            LinearLayout card = Ui.col(c);
            Ui.pad(card, 4, 4, 4, 4);
            card.setBackground(on ? Ui.ringBg(c, Ui.alpha(Ui.accent(c), 0x33), Ui.CARD, 9, Ui.accent(c))
                    : Ui.stateBg(c, 0x00000000, Ui.CARD, 9, 0, 0));
            LogoView poster = new LogoView(c, 110, 140, 8);
            card.addView(poster, new LinearLayout.LayoutParams(
                    Ui.dp(c, 110), Ui.dp(c, 148)));
            poster.setImage(sm.poster, plainName(sm));
            TextView t = Ui.text(c, plainName(sm), 10, Ui.TEXT, false);
            t.setMaxLines(3);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(t, new LinearLayout.LayoutParams(Ui.dp(c, 110),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            Ui.focusable(card);
            card.setTag(tag + sm.id);
            Ui.press(card, new Runnable() {
                @Override public void run() {
                    focusDetailAfterRender = true;
                    showDetail(sm);
                    scrollToTop();
                }
            }, null);
            row.addView(card);
        }
    }

    private void scrollToTop() {
        // The panel is inside a ScrollView; jump back up when a similar film opens.
        View parent = detail;
        while (parent != null && !(parent instanceof android.widget.ScrollView)) {
            parent = parent.getParent() instanceof View ? (View) parent.getParent() : null;
        }
        if (parent != null) ((android.widget.ScrollView) parent).scrollTo(0, 0);
    }

    private static final int SIMILAR_POOL = 1200;

    private java.util.List<Models.Movie> computeSimilar(String key, String id, String name, String group) {
        Source s = App.get().source;
        if (s == null) return new ArrayList<>();
        // Only the first SIMILAR_POOL rows (rowid order) are scored: a category can
        // hold tens of thousands of films and this runs on every panel open.
        java.util.List<Models.Movie> pool;
        try {
            pool = s.moviesPageAfter(group == null || group.isEmpty() ? null
                    : java.util.Collections.singletonList(group), 0, SIMILAR_POOL);
        } catch (Exception e) {
            pool = null;
        }
        if (pool == null || pool.isEmpty()) {
            try { pool = s.moviesPageAfter(null, 0, SIMILAR_POOL); } catch (Exception e) { pool = null; }
        }
        if (pool == null) return new ArrayList<>();
        java.util.Set<String> words = new java.util.LinkedHashSet<>();
        for (String w : Util.norm(name == null ? "" : name).split(" ")) {
            if (w.length() >= 4) words.add(w);
        }
        final java.util.Map<Models.Movie, Integer> score = new java.util.HashMap<>();
        for (Models.Movie c2 : pool) {
            if (c2 == null || c2.id == null || c2.id.equals(id) || blocked.contains(c2.group)) continue;
            String cn = Util.norm(c2.name);
            int sc = 0;
            for (String w : words) if (cn.contains(w)) sc += 3;
            sc += (int) (VodFilter.score(c2.rating) / 3);
            score.put(c2, sc);
        }
        java.util.List<Models.Movie> out = new ArrayList<>(score.keySet());
        java.util.Collections.sort(out, new java.util.Comparator<Models.Movie>() {
            @Override public int compare(Models.Movie a, Models.Movie b) {
                int sa = score.get(a) == null ? 0 : score.get(a);
                int sb = score.get(b) == null ? 0 : score.get(b);
                if (sa != sb) return sb - sa;
                return String.valueOf(a.name).compareToIgnoreCase(String.valueOf(b.name));
            }
        });
        // One per film, and not the open film in another version.
        java.util.List<Models.Movie> best = new ArrayList<>();
        java.util.Set<String> shown = new java.util.HashSet<>(java.util.Collections.singleton(key));
        for (Models.Movie x : out) {
            if (best.size() == 12) break;
            if (shown.add(com.npiptv.app.data.Titles.key(x))) best.add(x);
        }
        return best;
    }

    private void addFact(LinearLayout box, String label, String value) {
        TextView head = Ui.text(c, label.toUpperCase(), 11, Ui.DIM, true);
        head.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 2));
        box.addView(head);
        TextView body = Ui.text(c, value, 13, Ui.DIM, false);
        body.setMaxLines(4);
        body.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(body);
    }

    private static String year(String released) {
        if (released == null) return "";
        String t = released.trim();
        if (t.length() >= 4 && Character.isDigit(t.charAt(0))) return t.substring(0, 4);
        return t;
    }

    private void playMovie(Models.Movie m, boolean resume) {
        Source s = App.get().source;
        if (s == null) return;
        Players.Item it = new Players.Item();
        it.url = s.movieUrl(m);
        it.title = m.name;
        it.subtitle = m.group == null ? "" : categoryName(m.group);
        it.logo = m.poster;
        it.key = "vod:" + m.id;
        it.type = "vod";
        it.id = m.id;
        it.ext = m.ext;
        if (resume) {
            try {
                Models.Progress p = App.get().store.progress("vod:" + m.id);
                if (p != null && App.get().store.resumeEnabled()) it.startAt = p.position;
            } catch (Exception ignored) {}
        }
        Players.open(c, it);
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
        allCategories.add(new Models.Category("", Lang.t("All movies")));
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
        java.util.Set<String> picked = App.get().store.pickedGroups("movies");
        if (filterBtn != null) {
            String textFilter = App.get().store.categoryFilter("movies");
            boolean text = textFilter != null && !textFilter.trim().isEmpty();
            filterBtn.setText(text || !picked.isEmpty() ? Lang.t("FILTER") + " •" : Lang.t("FILTER"));
            filterBtn.setTextColor(text || !picked.isEmpty() ? 0xFF06121F : Ui.accent(c));
            filterBtn.setBackground(text || !picked.isEmpty()
                    ? Ui.ringBg(c, Ui.accent(c), Ui.accent(c), 6, 0)
                    : Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 6, 0, 0));
        }
        // Hoisted: hidden() returns a fresh copy per call.
        java.util.Map<String, String> hiddenCats = App.get().store.hidden("cat");
        String textFilter = App.get().store.categoryFilter("movies");
        for (Models.Category cat : allCategories) {
            if (cat.id.isEmpty()) { categories.add(cat); continue; }
            if (hiddenCats.containsKey(cat.id) || hiddenCats.containsKey(cat.name)) continue;
            if (!picked.isEmpty() && !picked.contains(cat.id)) continue;
            // Manually picked groups win over the text filter (see wantedCategories()).
            if (picked.isEmpty() && !Util.matchesCategoryFilter(cat.name, textFilter)) continue;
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
                    GroupPicker.show(c, "movies", Lang.t("Groups"), allCategories,
                            new Runnable() {
                                @Override public void run() {
                                    catId = "";
                                    applyCategoryFilter();
                                    loadMovies();
                                }
                            });
                } else if (index == 1) {
                    editTextFilter();
                } else {
                    App.get().store.setPickedGroups("movies",
                            new java.util.HashSet<String>());
                    catId = "";
                    applyCategoryFilter();
                    loadMovies();
                }
            }
        });
    }

    private void editTextFilter() {
        Dialogs.promptOptional(c, Lang.t("Only show groups with the words"), Lang.t("US, SE, UK  (empty = show all)"),
                App.get().store.categoryFilter("movies"), false, new Dialogs.TextOk() {
                    @Override public void ok(String value) {
                        App.get().store.setCategoryFilter("movies", value);
                        lastFilter = App.get().store.categoryFilter("movies");
                        applyCategoryFilter();
                        loadMovies();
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
                        loadMovies();
                    }
                });
    }

    private void confirmHideMovie(final Models.Movie m) {
        Dialogs.confirm(c, Lang.t("Hide movie"), m.name + Lang.t(" will be removed from the list."), new Runnable() {
            @Override public void run() {
                List<Models.Movie> same = sameFilm.get(com.npiptv.app.data.Titles.key(m));
                for (Models.Movie x : same == null ? java.util.Collections.singletonList(m) : same) {
                    App.get().store.hide("movie", x.id, x.name);
                }
                relatedCache.clear();
                lastHidden = -1;
                detailHandler.removeCallbacksAndMessages(null);
                if (selected == m) placeholder();
                loadMovies();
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

    private class MovieAdapter extends RecyclerView.Adapter<MovieAdapter.H> {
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
            // Focus + press listeners once per holder; the movie is read by position.
            box.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean hasFocus) {
                    v.animate().scaleX(hasFocus ? 1.04f : 1f).scaleY(hasFocus ? 1.04f : 1f)
                            .setDuration(110).start();
                    // The detail view is full screen now: it opens on OK only.
                }
            });
            Ui.pressIndexed(box, holder, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    // OK opens the full-screen detail view (info, cast, favourite,
                    // trailer, start); it does not start playback by itself.
                    if (pos >= movies.size()) return;
                    origin = movies.get(pos);
                    focusDetailAfterRender = true;
                    showDetail(origin);
                    detailScroll.scrollTo(0, 0);
                }
            }, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < movies.size()) confirmHideMovie(movies.get(pos));
                }
            });
            return holder;
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Models.Movie m = movies.get(position);
            holder.poster.setImage(m.poster, m.name);
            List<Models.Movie> same = sameFilm.get(com.npiptv.app.data.Titles.key(m));
            int versions = same == null ? 1 : same.size();
            holder.name.setText(versions > 1 ? plainName(m) : m.name);
            String meta = m.rating == null || m.rating.isEmpty() || m.rating.equals("0")
                    ? (m.ext == null ? "" : m.ext.toUpperCase())
                    : "★ " + m.rating;
            holder.rating.setText(versions > 1 ? meta + "  ·  " + versions + Lang.n(versions, " versions") : meta);
        }

        @Override public int getItemCount() { return movies.size(); }
    }

    /**
     * Full-screen panel that keeps D-pad focus inside itself, so moving past
     * the first/last control never lands on the grid or the nav column behind.
     */
    static final class PanelFrame extends FrameLayout {
        PanelFrame(Context c) { super(c); }

        @Override public View focusSearch(View focused, int direction) {
            View next = android.view.FocusFinder.getInstance().findNextFocus(this, focused, direction);
            return next != null ? next : focused;
        }
    }
}
