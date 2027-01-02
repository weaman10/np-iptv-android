package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.Epg;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;
import com.npiptv.app.data.VodFilter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Live TV as a TV guide: categories on the left, a time-based programme grid
 * with channel logos and programme blocks on the right.
 */
public class LiveScreen implements Screen {
    private static final long WINDOW_MS = 3 * 3600000L;
    private static final long SLOT_MS = 30 * 60000L;
    /** Channels fetched from SQLite per page. */
    private static final int PAGE = 50;
    /** The next page is fetched this many rows before the end, so that a held key never has to wait. */
    private static final int AHEAD = 30;
    /** Upper bound of channels kept in the list, so memory stays constant. */
    private static final int MAX_LOADED = 10000;

    private final Context c;
    private final FrameLayout root;
    private final RecyclerView catList, guide;
    private final TextView listStatus, emptyView;
    private final LinearLayout rulerSlots;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Handler healthHandler = new Handler(Looper.getMainLooper());

    private final List<Models.Category> allCategories = new ArrayList<>();
    /** The groups left by the filters; {@link #categories} holds the rows shown (countries folded). */
    private final List<Models.Category> groups = new ArrayList<>();
    private final LinearLayout cats;
    private final List<Models.Category> categories = new ArrayList<>();
    private List<VodFilter.Folder> lands = new ArrayList<>();
    /** Id of the country that is folded out, "" = none. */
    private String openLand = "";
    /**
     * Only the channels paged in so far (never the whole catalogue). Filtering
     * by group/text happens in SQL; hidden items/parental are filtered per page.
     */
    private final List<Models.Channel> channels = new ArrayList<>();
    /** Ids of categories removed by parental control (adult groups). */
    private final java.util.Set<String> blockedCategoryIds = new java.util.HashSet<>();
    private final Map<String, Integer> categoryHealth = new HashMap<>();
    private final Map<String, Integer> categoryGood = new HashMap<>();
    private final Map<String, String> catNames = new HashMap<>();

    private CatAdapter catAdapter;
    private FolderNav folders;
    private GuideAdapter guideAdapter;
    private String catId = "";
    private String lastFilter = "";
    private int lastHidden = -1;
    private int loadToken;
    private int healthToken;
    private boolean healthScheduled;
    private int healthRetries;
    private boolean firstLoad = true;
    /** Text in the search field; not empty = the list shows search hits instead of pages. */
    private String searchQuery = "";
    private android.widget.EditText searchInput;
    private static final int SEARCH_LIMIT = 500;
    private final Runnable searchTask = new Runnable() {
        @Override public void run() {
            String q = searchInput.getText().toString().trim();
            if (q.equals(searchQuery)) return;
            searchQuery = q;
            pendingFocusId = null;
            loadChannels();
        }
    };
    /** Keyset cursor: rowid of the last row read (0 = start). */
    private long lastRow;
    private boolean hasMore = true;
    private boolean loadingMore;
    private boolean capped;
    private boolean reloadOnResume;
    /** Consecutive pages that were fully filtered away (bounds chained loads). */
    private int emptyStreak;
    private static final int MAX_EMPTY_CHAIN = 20;
    private int totalLive;
    private Loader loader;
    private long windowStart;
    private TextView filterBtn;
    private boolean epgAnnounced;
    /** Channel to mark once the list has loaded (set when returning from the player). */
    private String pendingFocusId;
    /** Extra pages fetched while looking for {@link #pendingFocusId}. */
    private int pendingFocusPages;
    private static final int MAX_FOCUS_PAGES = 60;

    private final Runnable guideTick = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            boolean windowMoved = false;
            if (now - windowStart > 60 * 60000L) {
                resetWindow();
                rebuildRuler();
                windowMoved = true;
            }
            // Only the visible rows need new "now" cells; rebinding every row
            // each minute is wasted work (full rebind when the window moved).
            if (guideAdapter != null) {
                if (windowMoved) refreshVisibleRows(true);
                else refreshVisibleRows(false);
            }
            if (App.get().epg.isLoaded()) {
                if (!epgAnnounced) {
                    epgAnnounced = true;
                    rebuildRuler();
                    Ui.redrawList(root, guide, guideAdapter);
                }
            } else {
                ensureEpg();
            }
            h.postDelayed(this, 60000);
        }
    };

    /** Rebinds just the rows on screen (or everything when the time window moved). */
    private void refreshVisibleRows(boolean all) {
        if (guideAdapter == null) return;
        RecyclerView.LayoutManager lm = guide.getLayoutManager();
        if (all || !(lm instanceof LinearLayoutManager)) {
            Ui.redrawList(root, guide, guideAdapter);
            return;
        }
        int first = ((LinearLayoutManager) lm).findFirstVisibleItemPosition();
        int last = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        if (first < 0 || last < first) return;
        // A few rows beyond the screen too, so they do not show a stale "NU"
        // marker when scrolled back into view.
        int count = guideAdapter.getItemCount();
        if (count <= 0) return;
        first = Math.max(0, first - 3);
        last = Math.min(count - 1, last + 3);
        guideAdapter.notifyItemRangeChanged(first, last - first + 1);
    }

    public LiveScreen(Context c) {
        this.c = c;
        resetWindow();
        root = new FrameLayout(c);
        root.setBackgroundColor(Ui.BG);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        /* categories */
        cats = Ui.col(c);
        cats.setBackgroundColor(Ui.BG_SOFT);
        Ui.pad(cats, 8, 16, 8, 12);
        row.addView(cats, new LinearLayout.LayoutParams(
                Ui.dp(c, Ui.isCompact(c) ? 210 : 240), ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout catHeader = Ui.row(c, 6);
        catHeader.setGravity(Gravity.CENTER_VERTICAL);
        catHeader.setPadding(Ui.dp(c, 8), 0, Ui.dp(c, 2), Ui.dp(c, 8));
        TextView catHead = Ui.text(c, Lang.t("GROUPS"), 10, Ui.DIM, true);
        catHead.setLetterSpacing(0.14f);
        catHeader.addView(catHead, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        filterBtn = Ui.text(c, Lang.t("FILTER"), 9, Ui.accent(c), true);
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
        catList.setBackgroundColor(Color.TRANSPARENT);
        catList.setClipChildren(false);
        catList.setHasFixedSize(true);
        catList.setItemViewCacheSize(10);
        cats.addView(catList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        /* guide */
        LinearLayout right = Ui.col(c);
        right.setBackgroundColor(Ui.BG);
        row.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        LinearLayout head = Ui.row(c, 10);
        head.setGravity(Gravity.CENTER_VERTICAL);
        Ui.pad(head, 20, 14, 20, 8);
        head.addView(Ui.icon(c, R.drawable.ic_live, 20, Ui.accent(c)));
        head.addView(Ui.text(c, Lang.t("Live TV"), 25, Ui.TEXT, true));
        listStatus = Ui.text(c, "", 11, Ui.DIM, false);
        // Tap/OK to retry a failed load. Only focusable while there is an error to act on,
        // otherwise UP from the first channel row would land on an invisible target.
        Ui.focusable(listStatus);
        listStatus.setFocusable(false);
        listStatus.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(android.text.Editable e) {
                String t = e.toString();
                boolean err = t.startsWith(Lang.t("Error")) || t.startsWith(Lang.t("No account"));
                if (listStatus.isFocusable() == err) return;
                // Never drop focus on the floor while this label owns it: Android would
                // hand it to the navigation rail instead of the list.
                if (!err && listStatus.hasFocus()) {
                    View first = guide.getLayoutManager() != null
                            ? guide.getLayoutManager().findViewByPosition(0) : null;
                    if (first == null) return;
                    first.requestFocus();
                }
                listStatus.setFocusable(err);
            }
        });
        listStatus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (listStatus.getText().toString().startsWith(Lang.t("Error"))
                        || listStatus.getText().toString().startsWith(Lang.t("No account"))) {
                    loadCategories();
                }
            }
        });
        head.addView(listStatus, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(buildSearch(), new LinearLayout.LayoutParams(
                Ui.dp(c, Ui.isCompact(c) ? 180 : 280), Ui.dp(c, 42)));
        right.addView(head);

        LinearLayout rulerRow = Ui.row(c, 0);
        rulerRow.setPadding(Ui.dp(c, 20), 0, Ui.dp(c, 20), 0);
        View spacer = new View(c);
        rulerRow.addView(spacer, new LinearLayout.LayoutParams(
                Ui.dp(c, labelWidth()), Ui.dp(c, 26)));
        rulerSlots = Ui.row(c, 0);
        rulerSlots.setBackgroundColor(Ui.BG_SOFT);
        rulerRow.addView(rulerSlots, new LinearLayout.LayoutParams(
                0, Ui.dp(c, 26), 1));
        right.addView(rulerRow);

        FrameLayout guideWrap = new FrameLayout(c);
        guide = new RecyclerView(c);
        guide.setLayoutManager(Ui.list(c));
        Busy.placeholders(guide, listStatus);
        guide.setClipChildren(false);
        guide.setHasFixedSize(true);
        guide.setItemAnimator(null);
        guide.setItemViewCacheSize(18);
        guide.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                if (dy > 0) { emptyStreak = 0; maybeLoadMore(); }
            }
        });
        guide.setPadding(Ui.dp(c, 20), 0, Ui.dp(c, 20), Ui.dp(c, 16));
        guide.setClipToPadding(false);
        guideWrap.addView(guide, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        emptyView = Ui.text(c, Lang.t("No channels match the filter."), 14, Ui.DIM, false);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        guideWrap.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        right.addView(guideWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        folders = new FolderNav(catList, guide, new FolderNav.Host() {
            @Override public int selected() { return selectedFolder(); }
            @Override public void open(int pos) {
                pendingFocusId = null;
                catId = categories.get(pos).id;
                Ui.redrawList(root, catList, catAdapter);
                loadChannels();
            }
            @Override public boolean fold(int pos, boolean openOnly) {
                VodFilter.Folder land = landAt(pos);
                if (land == null) return false;
                boolean open = land.id.equals(openLand);
                if (open && openOnly) { ListPager.focusRow(catList, pos + 1); return true; }
                showLand(open ? "" : land.id, land.id);
                return true;
            }
            @Override public boolean foldUp(int pos) {
                if (pos < 0 || openLand.isEmpty() || !landOf(categories.get(pos).id).equals(openLand)) return false;
                showLand("", openLand);
                return true;
            }
        });
        rebuildRuler();

        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { startTicker(); }
            @Override public void onViewDetachedFromWindow(View v) {
                h.removeCallbacks(guideTick);
                healthHandler.removeCallbacksAndMessages(null);
                healthScheduled = false;
                // Drop late page answers and stop the animated loader.
                if (loadingMore) reloadOnResume = true;
                pendingFocusId = null;
                loadToken++;
                loadingMore = false;
                if (loader != null) { loader.stop(null); loader = null; }
            }
        });
    }

    private View buildSearch() {
        searchInput = new android.widget.EditText(c);
        searchInput.setHint(Lang.t("Search channel…"));
        searchInput.setHintTextColor(Ui.DIM);
        searchInput.setTextColor(Ui.TEXT);
        searchInput.setTextSize(14);
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(Ui.IME_SEARCH);
        searchInput.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 9, Ui.LINE, 1));
        searchInput.setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6));
        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) {
                h.removeCallbacks(searchTask);
                h.postDelayed(searchTask, 300);
            }
            @Override public void afterTextChanged(android.text.Editable e) { }
        });
        // OK on the focused field opens the keyboard (TVs do not do it by themselves).
        searchInput.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                keyboard().showSoftInput(searchInput, 0);
            }
        });
        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                h.removeCallbacks(searchTask);
                searchTask.run();
                keyboard().hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
                return true;
            }
        });
        return searchInput;
    }

    private android.view.inputmethod.InputMethodManager keyboard() {
        return (android.view.inputmethod.InputMethodManager)
                c.getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    private int labelWidth() {
        return Ui.isCompact(c) ? 210 : 240;
    }

    private void resetWindow() {
        long now = System.currentTimeMillis();
        long slot = 15 * 60000L;
        windowStart = (now / slot) * slot - 30 * 60000L;
    }

    private void rebuildRuler() {
        if (rulerSlots == null) return;
        rulerSlots.removeAllViews();
        long now = System.currentTimeMillis();
        for (long t = windowStart; t < windowStart + WINDOW_MS; t += SLOT_MS) {
            TextView slot = Ui.text(c, Util.hm(t), 9,
                    t <= now ? Ui.DIM : Ui.TEXT, false);
            slot.setPadding(Ui.dp(c, 3), 0, 0, 0);
            slot.setGravity(Gravity.CENTER_VERTICAL);
            if (t <= now && t + SLOT_MS > now) slot.setTextColor(Ui.accent(c));
            View divider = new View(c);
            divider.setBackgroundColor(0x22FFFFFF);
            LinearLayout wrapper = Ui.row(c, 0);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(c, 1),
                    Ui.dp(c, 14));
            wrapper.addView(divider, dlp);
            wrapper.addView(slot);
            rulerSlots.addView(wrapper, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 30));
        }
    }

    private void startTicker() {
        h.removeCallbacks(guideTick);
        h.post(guideTick);
    }

    private void ensureEpg() {
        Epg epg = App.get().epg;
        if (epg.isLoaded()) {
            epgAnnounced = true;
            rebuildRuler();
            Ui.redrawList(root, guide, guideAdapter);
            return;
        }
        epg.load(new Epg.Callback() {
            @Override public void done(int n, String error) {
                App.get().ui(new Runnable() {
                    @Override public void run() {
                        epgAnnounced = true;
                        resetWindow();
                        rebuildRuler();
                        Ui.redrawList(root, guide, guideAdapter);
                    }
                });
            }
        });
    }

    @Override public View view() { return root; }
    @Override public View side() { return cats; }

    @Override public void onResume() {
        startTicker();
        if (firstLoad) {
            firstLoad = false;
            loadCategories();
            return;
        }
        String filter = App.get().store.categoryFilter();
        int hidden = App.get().store.hiddenVersion();
        if (allCategories.isEmpty()) {   // left the screen before the first load was done
            reloadOnResume = false;
            loadCategories();
        } else if (reloadOnResume) {
            reloadOnResume = false;
            lastFilter = filter;
            lastHidden = hidden;
            applyCategoryFilter();
            loadChannels();
        } else if (!filter.equals(lastFilter) || hidden != lastHidden) {
            lastFilter = filter;
            lastHidden = hidden;
            applyCategoryFilter();
            loadChannels();
            updateCategoryHealth();
        }
        resetWindow();
        rebuildRuler();
        Ui.redrawList(root, guide, guideAdapter);
    }

    @Override public boolean onBack() {
        if (searchInput.length() > 0) {
            // Focus first: the list is about to be emptied and would drop it on the rail.
            searchInput.requestFocus();
            searchInput.setText("");
            h.removeCallbacks(searchTask);
            searchTask.run();
            return true;
        }
        return folders.back();
    }

    @Override public boolean onKey(android.view.KeyEvent e) { return folders.onKey(e); }

    @Override public boolean onEnter() { folders.enter(); return true; }

    /** The open folder; "Alla" when it is no longer in the list. */
    private int selectedFolder() {
        int i = rowOf(catId);
        if (i < 0) i = rowOf(landOf(catId));   // its country is folded
        return i >= 0 ? i : categories.isEmpty() ? -1 : 0;
    }

    private int rowOf(String id) {
        for (int i = 0; i < categories.size(); i++) if (categories.get(i).id.equals(id)) return i;
        return -1;
    }

    private VodFilter.Folder landAt(int pos) {
        if (pos >= 0 && pos < categories.size()) {
            for (VodFilter.Folder f : lands) if (f.id.equals(categories.get(pos).id)) return f;
        }
        return null;
    }

    /** The country a group is folded into, "" when there are no countries. */
    private String landOf(String id) {
        for (VodFilter.Folder f : lands) for (Models.Category cat : f.cats) if (cat.id.equals(id)) return f.id;
        return "";
    }

    /** The rows: "Alla kanaler", then the countries with the groups of the open one below it. */
    private void buildRows() {
        categories.clear();
        List<Models.Category> named = new ArrayList<>();
        for (Models.Category cat : groups) if (cat.id.isEmpty()) categories.add(cat); else named.add(cat);
        lands = VodFilter.folders(named);
        if (lands.isEmpty()) categories.addAll(named);
        for (VodFilter.Folder f : lands) {
            categories.add(new Models.Category(f.id, f.name));
            if (f.id.equals(openLand)) categories.addAll(f.cats);
        }
    }

    /** Only one country is open at a time, so the list never gets long again. */
    private void showLand(String open, String focus) {
        openLand = open;
        buildRows();
        int pos = Math.max(0, rowOf(focus));
        Ui.redrawList(root, catList, catAdapter, pos);
        ((LinearLayoutManager) catList.getLayoutManager()).scrollToPositionWithOffset(Math.max(0, pos - 1), 0);
    }

    /**
     * Opens the given category and marks the channel in the list. Used when the
     * user leaves the player with BACK so the list shows where he came from.
     */
    public void focusChannel(String categoryId, String channelId) {
        folders.cancel();
        pendingFocusId = channelId == null || channelId.isEmpty() ? null : channelId;
        pendingFocusPages = 0;
        // Coming back from a search hit: keep the hits instead of opening its category.
        String cat = categoryId == null || !searchQuery.isEmpty() ? "" : categoryId;
        if (!cat.isEmpty() && !cat.equals(catId)) {
            catId = cat;
            openLand = landOf(cat);
            buildRows();
            Ui.redrawList(root, catList, catAdapter);
            scrollCategoryIntoView();
            // Before the categories are known loadCategories() will load the
            // channels with the new catId by itself.
            if (allCategories.size() > 0) {
                applyCategoryFilter();
                loadChannels();
            }
            return;
        }
        scrollCategoryIntoView();
        if (!loadingMore && guideAdapter != null) applyPendingFocus();
    }

    private void scrollCategoryIntoView() {
        for (int i = 0; i < categories.size(); i++) {
            if (categories.get(i).id.equals(catId)) {
                catList.scrollToPosition(i);
                return;
            }
        }
    }

    /**
     * Looks for {@link #pendingFocusId} in the loaded channels. Pages in more
     * (bounded) when it is not there yet; falls back to the top of the list.
     */
    private void applyPendingFocus() {
        if (pendingFocusId == null) return;
        for (int i = 0; i < channels.size(); i++) {
            if (pendingFocusId.equals(channels.get(i).id)) {
                pendingFocusId = null;
                focusRow(i, 0);
                return;
            }
        }
        if (hasMore && pendingFocusPages < MAX_FOCUS_PAGES) {
            pendingFocusPages++;
            emptyStreak = 0;
            loadMore();
            return;
        }
        // Not found (or list exhausted): leave the list at the top.
        pendingFocusId = null;
        if (!channels.isEmpty()) focusRow(0, 0);
    }

    private void focusRow(final int pos, final int attempt) {
        final LinearLayoutManager lm = (LinearLayoutManager) guide.getLayoutManager();
        if (lm == null) return;
        if (attempt == 0) {
            // Still on screen (back from the player): leave the list where it was.
            View shown = guide.isLayoutRequested() ? null : lm.findViewByPosition(pos);
            if (shown != null && lm.isViewPartiallyVisible(shown, true, true) && Ui.focusFirst(shown)) return;
            lm.scrollToPositionWithOffset(pos, Ui.dp(c, 60));
        }
        guide.post(new Runnable() {
            @Override public void run() {
                View v = lm.findViewByPosition(pos);
                if (v != null) {
                    Ui.focusFirst(v);
                } else if (attempt < 3) {
                    guide.postDelayed(new Runnable() {
                        @Override public void run() { focusRow(pos, attempt + 1); }
                    }, 80);
                }
            }
        });
    }

    private void loadCategories() {
        final Source s = App.get().source;
        if (s == null) { pendingFocusId = null; listStatus.setText(Lang.t("No account")); return; }
        if (loader != null) loader.stop(null);
        loader = Loader.start(c, listStatus, Lang.t("Loading channels"), "channels", "live");
        App.get().bg(new App.Job<List<Models.Category>>() {
            @Override public List<Models.Category> run() throws Exception { return s.liveCategories(); }
        }, new App.Done<List<Models.Category>>() {
            @Override public void done(List<Models.Category> value, Exception e) {
                if (e != null) {
                    pendingFocusId = null;
                    if (loader != null) { loader.stop(null); loader = null; }
                    App.logError("live", e);
                    String msg = e.getMessage();
                    listStatus.setText(Lang.t("Error: ") + (msg == null ? e.getClass().getSimpleName() : msg)
                            + Lang.t("  ·  press to try again"));
                    return;
                }
                allCategories.clear();
                allCategories.add(new Models.Category("", Lang.t("All channels")));
                blockedCategoryIds.clear();
                boolean parental = false;
                try { parental = App.get().store.parentalEnabled(); } catch (Exception ignored) {}
                if (value != null) {
                    for (Models.Category cat : value) {
                        if (!parental || !Util.isAdult(cat.name)) allCategories.add(cat);
                        else if (cat.id != null) blockedCategoryIds.add(cat.id);
                    }
                }
                lastFilter = App.get().store.categoryFilter();
                lastHidden = App.get().store.hiddenVersion();
                applyCategoryFilter();
                if (catAdapter == null) {
                    catAdapter = new CatAdapter();
                    catList.setAdapter(catAdapter);
                    catList.addItemDecoration(new Space(0, 2));
                }
                loadChannels();
            }
        });
    }

    /** Restart paging from the first row with the current group/text filter. */
    private void loadChannels() {
        MoveMode.stop();
        lastRow = 0;
        hasMore = true;
        loadingMore = false;
        capped = false;
        emptyStreak = 0;
        if (guide.hasFocus()) folders.focusFolder();   // the focused row is about to disappear
        channels.clear();
        if (guideAdapter != null) guideAdapter.notifyDataSetChanged();
        loadPage(true);
    }

    private void loadMore() {
        if (loadingMore || !hasMore) return;
        loadingMore = true;
        loadPage(false);
    }

    /** Fill the viewport when filtering leaves a page shorter than the screen. */
    private void maybeLoadMore() {
        if (loadingMore || !hasMore || guideAdapter == null) return;
        if (emptyStreak >= MAX_EMPTY_CHAIN) {
            // Many pages in a row were filtered away: stop paging and say so
            // instead of leaving the list on "Laddar kanaler…" forever.
            if (hasMore) {
                hasMore = false;
                updateListStatus();
                showEmpty();
            }
            return;
        }
        RecyclerView.LayoutManager lm = guide.getLayoutManager();
        if (lm == null) return;
        int last = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        if (last >= guideAdapter.getItemCount() - AHEAD) loadMore();
    }

    /**
     * Resolves selected groups, the clicked category and the text filter to
     * category ids so SQLite does the narrowing. null = no restriction (also
     * when the category list is not known yet or the selection is huge).
     */
    private List<String> wantedCategories() {
        if (!catId.isEmpty()) return java.util.Collections.singletonList(catId);
        java.util.Set<String> picked = App.get().store.pickedGroups("live");
        String filter = App.get().store.categoryFilter();
        boolean text = filter != null && !filter.trim().isEmpty();
        java.util.Set<String> want = picked.isEmpty() ? null
                : new java.util.LinkedHashSet<String>(picked);
        if (text) {
            if (allCategories.size() <= 1) return null;
            java.util.Set<String> ids = new java.util.LinkedHashSet<>();
            for (Models.Category cat : allCategories) {
                if (cat.id == null || cat.id.isEmpty()) continue;
                if (Util.matchesCategoryFilter(cat.name, filter)) ids.add(cat.id);
            }
            if (want == null) want = ids;
            else want.retainAll(ids);
        }
        if (want == null) return null;
        // SQLite limits bound parameters; fall back to per-page filtering.
        if (want.size() > 400) return null;
        return new ArrayList<>(want);
    }

    /**
     * Category ids that must never be listed (hidden categories, adult groups
     * under parental control). null when the list is too long for SQLite's
     * bound-parameter limit - the per-page filter still applies then.
     */
    private List<String> excludedCategories() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>(blockedCategoryIds);
        Map<String, String> hiddenCats = App.get().store.hidden("cat");
        for (String key : hiddenCats.keySet()) if (key != null && !key.isEmpty()) out.add(key);
        for (Models.Category cat : allCategories) {
            if (cat.id == null || cat.id.isEmpty()) continue;
            if (hiddenCats.containsKey(cat.name)) out.add(cat.id);
        }
        if (out.size() > 400) return null;
        return new ArrayList<>(out);
    }

    private static final class PageResult {
        boolean widened;
        List<Models.Channel> items;
        int total;
    }

    private boolean searchWidened;

    private void loadPage(final boolean initial) {
        final Source s = App.get().source;
        if (s == null) { pendingFocusId = null; listStatus.setText(Lang.t("No account")); return; }
        final String q = searchQuery;
        // A search covers every group that is not hidden, or only the clicked category.
        final List<String> wanted = q.isEmpty() ? wantedCategories()
                : catId.isEmpty() ? null : java.util.Collections.singletonList(catId);
        if (wanted != null && wanted.isEmpty()) {
            loadToken++;
            channels.clear();
            loadingMore = false;
            hasMore = false;
            if (loader != null) { loader.stop(null); loader = null; }
            ensureGuideAdapter();
            guideAdapter.notifyDataSetChanged();
            listStatus.setText(Lang.t("0 channels  ·  no groups match the filter"));
            pendingFocusId = null;
            showEmpty();
            folders.onLoaded(false);
            return;
        }
        final int token = ++loadToken;
        final long at = lastRow;
        loadingMore = true;
        if (initial) {
            if (loader != null) loader.stop(null);
            loader = Loader.start(c, listStatus, Lang.t("Loading channels"), "channels", "live");
        }
        final List<String> excluded = excludedCategories();
        final boolean wantTotal = initial && wanted == null;
        App.get().bg(new App.Job<PageResult>() {
            @Override public PageResult run() throws Exception {
                PageResult r = new PageResult();
                if (!q.isEmpty()) {
                    r.items = s.searchLive(q, SEARCH_LIMIT, wanted, null);
                    if (r.items.isEmpty() && wanted != null) {
                        // Nothing in the clicked group: show where the channel is instead.
                        r.items = s.searchLive(q, SEARCH_LIMIT, null, null);
                        r.widened = true;
                    }
                    return r;
                }
                r.items = s.livePageAfter(wanted, excluded, at, PAGE);
                if (wantTotal) {
                    try { r.total = s.liveCount(); } catch (Exception ignored) {}
                }
                return r;
            }
        }, new App.Done<PageResult>() {
            @Override public void done(PageResult value, Exception e) {
                if (token != loadToken) return;
                loadingMore = false;
                if (loader != null) { loader.stop(null); loader = null; }
                if (e != null) {
                    pendingFocusId = null;
                    App.logError("live", e);
                    String msg = e.getMessage();
                    listStatus.setText(Lang.t("Error: ") + (msg == null ? e.getClass().getSimpleName() : msg)
                            + Lang.t("  ·  press to try again"));
                    return;
                }
                if (value != null && value.total > 0) totalLive = value.total;
                searchWidened = value != null && value.widened;
                List<Models.Channel> items = value == null ? null : value.items;
                Map<String, String> hiddenCats = App.get().store.hidden("cat");
                Map<String, String> hiddenChannels = App.get().store.hidden("live");
                String filter = q.isEmpty() ? App.get().store.categoryFilter() : "";
                // Hidden categories are filtered explicitly below, so they do not
                // count as "narrowing" (that would drop channels with unknown group).
                java.util.Set<String> pickedGroups = q.isEmpty()
                        ? App.get().store.pickedGroups("live") : new java.util.HashSet<String>();
                boolean textFilter = !filter.trim().isEmpty();
                boolean narrowed = textFilter || !pickedGroups.isEmpty();
                int received = items == null ? 0 : items.size();
                int before = channels.size();
                if (items != null) {
                    for (Models.Channel ch : items) {
                        if (hiddenChannels.containsKey(ch.id)) continue;
                        if (hiddenCats.containsKey(ch.group)) continue;
                        if (blockedCategoryIds.contains(ch.group)) continue;
                        if (!catId.isEmpty() && !value.widened && !catId.equals(ch.group)) continue;
                        String cat = catNames.get(ch.group);
                        if (cat == null) {
                            // Unknown group: keep it only when nothing narrows the list.
                            if (narrowed) continue;
                        } else {
                            if (hiddenCats.containsKey(cat)) continue;
                            if (!pickedGroups.isEmpty() && !pickedGroups.contains(ch.group)) continue;
                            if (textFilter && !Util.matchesCategoryFilter(cat, filter)) continue;
                        }
                        channels.add(ch);
                    }
                }
                if (items != null && !items.isEmpty()) lastRow = items.get(items.size() - 1).row;
                emptyStreak = (received > 0 && channels.size() == before) ? emptyStreak + 1 : 0;
                hasMore = q.isEmpty() && received == PAGE;
                if (hasMore && channels.size() >= MAX_LOADED) {
                    hasMore = false;
                    capped = true;
                }
                updateListStatus();
                boolean first = guideAdapter == null;
                ensureGuideAdapter();
                if (initial || channels.size() == before) {
                    guideAdapter.notifyDataSetChanged();
                } else {
                    guideAdapter.notifyItemRangeInserted(before, channels.size() - before);
                }
                showEmpty();
                if (initial) {
                    ensureEpg();
                    if (!healthScheduled) {
                        healthScheduled = true;
                        scheduleHealthRefresh();
                    }
                    rebuildRuler();
                    Ui.redrawList(root, catList, catAdapter);
                }
                guide.post(new Runnable() {
                    @Override public void run() {
                        if (pendingFocusId != null) {
                            applyPendingFocus();
                            return;
                        }
                        if (initial) folders.onLoaded(!channels.isEmpty());
                        maybeLoadMore();
                    }
                });
            }
        });
    }

    private void ensureGuideAdapter() {
        if (guideAdapter == null) {
            guideAdapter = new GuideAdapter();
            guide.setAdapter(guideAdapter);
        }
    }

    private void updateListStatus() {
        String filter = App.get().store.categoryFilter();
        boolean noFilter = filter.trim().isEmpty()
                && App.get().store.pickedGroups("live").isEmpty() && catId.isEmpty();
        if (!searchQuery.isEmpty()) {
            listStatus.setText(channels.size() + (channels.size() == 1 ? Lang.t(" result") : Lang.n(channels.size(), " results"))
                    + (searchWidened && !channels.isEmpty() ? Lang.t(" in other groups") : ""));
        } else if (channels.isEmpty()) {
            listStatus.setText(hasMore ? Lang.t("Loading channels…")
                    : (filter.trim().isEmpty() ? Lang.t("0 channels") : Lang.t("0 channels  ·  filter: ") + filter));
        } else if (capped) {
            listStatus.setText(Lang.t("Showing ") + channels.size()
                    + Lang.n(channels.size(), " channels – choose a group or set a filter"));
        } else if (hasMore) {
            listStatus.setText(channels.size() + Lang.n(channels.size(), " channels  ·  more…")
                    + (noFilter && totalLive > 0 ? Lang.t(" (of ") + totalLive + ")" : ""));
        } else {
            listStatus.setText(channels.size() + Lang.n(channels.size(), " channels"));
        }
    }

    private void showEmpty() {
        String filter = App.get().store.categoryFilter();
        boolean empty = channels.isEmpty() && !hasMore && !loadingMore;
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        emptyView.setText(!searchQuery.isEmpty() ? Lang.t("No channels match \"") + searchQuery + "\"."
                : filter.trim().isEmpty()
                ? Lang.t("No channels found.")
                : Lang.t("Your filters hide every channel here.\nChange them in Settings → Filters and lock."));
    }

    private void applyCategoryFilter() {
        catNames.clear();
        for (Models.Category cat : allCategories) catNames.put(cat.id, cat.name);
        if (filterBtn != null) {
            boolean active = App.get().store.categoryFilter() != null
                    && !App.get().store.categoryFilter().trim().isEmpty()
                    || GroupPicker.active("live");
            String picked = GroupPicker.summary("live");
            filterBtn.setText(picked.isEmpty()
                    ? (active ? Lang.t("FILTER") + " •" : Lang.t("FILTER")) : Lang.t("FILTER") + " •");
            filterBtn.setTextColor(active ? 0xFF06121F : Ui.accent(c));
            filterBtn.setBackground(active
                    ? Ui.ringBg(c, Ui.accent(c), Ui.accent(c), 6, 0)
                    : Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 6, 0, 0));
        }
        groups.clear();
        Map<String, String> hidden = App.get().store.hidden("cat");
        String filter = App.get().store.categoryFilter();
        java.util.Set<String> picked = App.get().store.pickedGroups("live");
        boolean parental = false;
        try { parental = App.get().store.parentalEnabled(); } catch (Exception ignored) {}
        for (Models.Category cat : allCategories) {
            if (cat.id.isEmpty()) { groups.add(cat); continue; }
            if (hidden.containsKey(cat.id) || hidden.containsKey(cat.name)) continue;
            if (parental && Util.isAdult(cat.name)) continue;
            if (!picked.isEmpty() && !picked.contains(cat.id)) continue;
            if (!Util.matchesCategoryFilter(cat.name, filter)) continue;
            groups.add(cat);
        }
        if (!catId.isEmpty()) {
            boolean stillVisible = false;
            for (Models.Category cat : groups) if (cat.id.equals(catId)) stillVisible = true;
            if (!stillVisible) catId = "";
        }
        buildRows();
        if (!catId.isEmpty()) {
            openLand = landOf(catId);
            buildRows();
        }
        Ui.redrawList(root, catList, catAdapter);
    }

    /**
     * Per-group health counts. Streams (id, group) pairs from SQLite in slices
     * on a worker thread, so no channel list is needed in memory.
     */
    private void updateCategoryHealth() {
        final HealthTest health = HealthTest.get(c);
        if (!health.isLoaded()) return;
        final int token = ++healthToken;
        if (health.counts().total() == 0) {
            categoryHealth.clear();
            categoryGood.clear();
            Ui.redrawList(root, catList, catAdapter);
            return;
        }
        final Source s = App.get().source;
        if (s == null) return;
        final java.util.Set<String> hiddenChannels =
                new java.util.HashSet<>(App.get().store.hidden("live").keySet());
        final Map<String, String> hiddenCats = new HashMap<>(App.get().store.hidden("cat"));
        final Map<String, String> names = new HashMap<>(catNames);
        final Map<String, Integer> bad = new HashMap<>();
        final Map<String, Integer> good = new HashMap<>();
        App.get().bg(new App.Job<Boolean>() {
            @Override public Boolean run() throws Exception {
                s.scanLive(new Source.ChannelVisitor() {
                    @Override public void visit(String id, String group) {
                        if (token != healthToken) return;
                        if (hiddenChannels.contains(id)) return;
                        if (hiddenCats.containsKey(group)) return;
                        String catName = names.get(group);
                        if (catName != null && hiddenCats.containsKey(catName)) return;
                        String state = health.state(id);
                        if (state == null || state.isEmpty()) return;
                        if ("bad".equals(state)) {
                            Integer n = bad.get(group);
                            bad.put(group, n == null ? 1 : n + 1);
                        } else if ("ok".equals(state)) {
                            Integer n = good.get(group);
                            good.put(group, n == null ? 1 : n + 1);
                        }
                    }
                });
                return Boolean.TRUE;
            }
        }, new App.Done<Boolean>() {
            @Override public void done(Boolean value, Exception e) {
                if (token != healthToken || e != null) return;
                categoryHealth.clear();
                categoryGood.clear();
                categoryHealth.putAll(bad);
                categoryGood.putAll(good);
                Ui.redrawList(root, catList, catAdapter);
            }
        });
    }

    private void scheduleHealthRefresh() {
        healthRetries = 0;
        healthHandler.removeCallbacksAndMessages(null);
        healthHandler.postDelayed(new Runnable() {
            @Override public void run() {
                HealthTest health = HealthTest.get(c);
                if (health.isLoaded()) {
                    updateCategoryHealth();
                    Ui.redrawList(root, guide, guideAdapter);
                } else if (healthRetries++ < 8) {
                    healthHandler.postDelayed(this, 1200);
                }
            }
        }, 1200);
    }

    private void editCategoryFilter() {
        Dialogs.choose(c, Lang.t("Filter"), new String[]{
                Lang.t("Choose groups…"),
                Lang.t("Only show groups with the words…"),
                Lang.t("Show all groups")
        }, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index == 0) pickGroups();
                else if (index == 1) editTextFilter();
                else {
                    App.get().store.setPickedGroups("live", new java.util.HashSet<String>());
                    App.get().store.setCategoryFilter("");
                    lastFilter = "";
                    refreshAfterGroups();
                }
            }
        });
    }

    private void pickGroups() {
        GroupPicker.show(c, "live", Lang.t("Groups in Live TV"), allCategories,
                new Runnable() {
                    @Override public void run() { refreshAfterGroups(); }
                });
    }

    private void refreshAfterGroups() {
        catId = "";
        applyCategoryFilter();
        loadChannels();
    }

    private void editTextFilter() {
        Dialogs.promptOptional(c, Lang.t("Only show groups with the words"), Lang.t("US, SE, UK  (empty = show all)"),
                App.get().store.categoryFilter(), false, new Dialogs.TextOk() {
                    @Override public void ok(String value) {
                        App.get().store.setCategoryFilter(value);
                        lastFilter = App.get().store.categoryFilter();
                        applyCategoryFilter();
                        loadChannels();
                        Dialogs.info(c, Lang.t("Saved"),
                                value == null || value.trim().isEmpty()
                                        ? Lang.t("All groups are shown again.")
                                        : Lang.t("Showing groups that contain: ") + value);
                    }
                });
    }

    private void showCategoryActions(final Models.Category cat) {
        String title = cat.id.isEmpty() ? Lang.t("All channels") : cat.name;
        Dialogs.choose(c, title, cat.id.isEmpty() ? new String[]{Lang.t("Test the channels in the list")}
                : new String[]{Lang.t("Test the channels in the list"), Lang.t("Hide the group")}, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index == 0) testCategory(cat);
                else if (index == 1) confirmHideCategory(cat);
            }
        });
    }

    /** Reads the category's channels from SQLite on demand (for the health test only). */
    private void testCategory(final Models.Category cat) {
        final Source s = App.get().source;
        if (s == null) return;
        final List<String> ids = new ArrayList<>();
        if (cat.id.isEmpty()) {
            List<String> w = wantedCategories();
            if (w != null) ids.addAll(w);
        } else {
            ids.add(cat.id);
        }
        final boolean everything = cat.id.isEmpty() && ids.isEmpty();
        final Map<String, String> hiddenChannels = new HashMap<>(App.get().store.hidden("live"));
        final Map<String, String> hiddenCats = new HashMap<>(App.get().store.hidden("cat"));
        final java.util.Set<String> blocked = new java.util.HashSet<>(blockedCategoryIds);
        final Map<String, String> names = new HashMap<>(catNames);
        App.get().bg(new App.Job<List<Models.Channel>>() {
            @Override public List<Models.Channel> run() throws Exception {
                List<Models.Channel> raw = new ArrayList<>();
                if (everything) {
                    raw.addAll(s.livePage("", 0, 0));
                } else {
                    // Chunk the ids to stay below SQLite's bound-parameter limit.
                    for (int i = 0; i < ids.size(); i += 300) {
                        raw.addAll(s.livePageIn(
                                ids.subList(i, Math.min(ids.size(), i + 300)), 0, 0));
                    }
                }
                List<Models.Channel> out = new ArrayList<>();
                for (Models.Channel ch : raw) {
                    if (hiddenChannels.containsKey(ch.id)) continue;
                    if (hiddenCats.containsKey(ch.group)) continue;
                    if (blocked.contains(ch.group)) continue;
                    String name = names.get(ch.group);
                    if (name != null && hiddenCats.containsKey(name)) continue;
                    out.add(ch);
                }
                return out;
            }
        }, new App.Done<List<Models.Channel>>() {
            @Override public void done(List<Models.Channel> value, Exception e) {
                if (e != null) { App.logError("live", e); return; }
                startHealthTest(value == null ? new ArrayList<Models.Channel>() : value);
            }
        });
    }

    private void showChannelActions(final Models.Channel ch) {
        ChannelMenu.show(c, ch, new Runnable() {
            @Override public void run() {
                Ui.redrawList(root, guide, guideAdapter);
                scheduleHealthRefresh();
            }
        }, new Runnable() {
            @Override public void run() { confirmHideChannel(ch); }
        }, !searchQuery.isEmpty() || channels.size() < 2 ? null : new Runnable() {
            @Override public void run() { startMove(ch); }
        });
    }

    private void startMove(Models.Channel ch) {
        MoveMode.start((android.app.Activity) c, guide, channels.indexOf(ch), ch.name, new MoveMode.Host() {
            @Override public int size() { return channels.size(); }
            @Override public void move(int from, int to) {
                channels.add(to, channels.remove(from));
                guideAdapter.notifyItemMoved(from, to);
                guideAdapter.notifyItemRangeChanged(Math.min(from, to), Math.abs(from - to) + 1);   // the place numbers
                emptyStreak = 0;
                guide.post(new Runnable() { @Override public void run() { maybeLoadMore(); } });
            }
            @Override public void save(int from, int to) { saveMove(from, to); }
        });
    }

    /** The channel now at {@code to} stays there: next to the one above it (the top one before the second). */
    private void saveMove(int from, int to) {
        final Source s = App.get().source;
        if (s == null) return;
        // Only the groups it passed change places, however many hidden channels lie between.
        java.util.Set<String> passed = new java.util.LinkedHashSet<>();
        for (int i = Math.min(from, to); i <= Math.max(from, to); i++) passed.add(channels.get(i).group);
        // The one it now stands next to can be just outside that stretch.
        final Models.Channel next = channels.get(to > 0 ? to - 1 : 1);
        passed.add(next.group);
        final com.npiptv.app.data.Store.Move move = new com.npiptv.app.data.Store.Move(
                passed.contains(null) || passed.size() > 400 ? null : new ArrayList<>(passed),
                channels.get(to).id, next.id, to > 0);
        App.get().bg(new App.Job<Boolean>() {
            @Override public Boolean run() throws Exception { return s.moveLive(move); }
        }, new App.Done<Boolean>() {
            @Override public void done(Boolean ok, Exception e) {
                if (e == null && Boolean.TRUE.equals(ok)) return;
                if (e != null) App.logError("channel order", e);
                Dialogs.info(c, Lang.t("Not saved"), Lang.t("The channel could not be moved. Try again when the list has finished loading."));
                loadChannels();
            }
        });
    }

    private void startHealthTest(final List<Models.Channel> list) {
        if (list.isEmpty()) { Dialogs.info(c, Lang.t("Channel test"), Lang.t("There are no channels to test here.")); return; }
        MiniPlayer.askStop(c, new Runnable() {
            @Override public void run() {
                HealthTest test = HealthTest.get(c);
                if (test.startSubset(list)) {
                    Dialogs.info(c, Lang.t("Channel test started"), Lang.t("Testing ") + list.size()
                            + Lang.n(list.size(), " channels in the background. Open Channel test for progress."));
                    scheduleHealthRefresh();
                } else {
                    Dialogs.info(c, Lang.t("Channel test"), Lang.t("A test is already running. Cancel it first in Channel test."));
                }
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
                        lastHidden = App.get().store.hiddenVersion();
                        applyCategoryFilter();
                        loadChannels();
                        updateCategoryHealth();
                    }
                });
    }

    private void confirmHideChannel(final Models.Channel ch) {
        Dialogs.confirm(c, Lang.t("Hide channel"),
                ch.name + Lang.t(" will be removed from the list. You can show it again in Settings → Filters and lock."),
                new Runnable() {
                    @Override public void run() {
                        App.get().store.hide("live", ch.id, ch.name);
                        lastHidden = App.get().store.hiddenVersion();
                        int at = channels.indexOf(ch);
                        if (at >= 0) {
                            channels.remove(at);
                            if (guideAdapter != null) guideAdapter.notifyItemRemoved(at);
                            // Focus same row if possible, otherwise previous row.
                            int focusIdx = at < channels.size() ? at : channels.size() - 1;
                            if (focusIdx >= 0) {
                                final int idx = focusIdx;
                                guide.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        View w = guide.getLayoutManager().findViewByPosition(idx);
                                        if (w != null) Ui.focusFirst(w);
                                    }
                                }, 80);
                            } else {
                                Ui.focusFirst(root);
                            }
                        }
                        updateListStatus();
                        showEmpty();
                        updateCategoryHealth();
                        maybeLoadMore();
                    }
                });
    }

    private void play(final Models.Channel ch) {
        Source s = App.get().source;
        if (s == null) return;
        Players.Item it = new Players.Item();
        it.url = s.liveUrl(ch);
        it.altUrl = s.liveUrlAlt(ch);
        it.title = ch.name;
        long now = System.currentTimeMillis();
        Models.Program p = App.get().epg.now(ch);
        it.subtitle = p == null ? Lang.t("Live broadcast") : p.title;
        it.logo = ch.logo;
        it.live = true;
        it.epgId = ch.epgId;
        // A widened search also finds channels outside the folder: zap on from where the channel is.
        it.categoryId = catId.isEmpty() || ch.group == null ? catId : ch.group;
        it.blockedGroups = blockedCategoryIds.toArray(new String[0]);
        it.key = "live:" + ch.id;
        it.type = "live";
        it.id = ch.id;
        it.origin = "live";
        try {
            App.get().store.addRecent(ch);
            App.get().store.setLastChannel(ch.id);
        } catch (Exception ignored) {}
        Players.open(c, it);
    }

    /* ---------------- categories ---------------- */

    private class CatAdapter extends RecyclerView.Adapter<CatAdapter.H> {
        class H extends RecyclerView.ViewHolder {
            final LinearLayout box;
            final TextView label, goodBadge, badge;
            H(LinearLayout v) {
                super(v);
                box = v;
                label = (TextView) v.getChildAt(0);
                goodBadge = (TextView) v.getChildAt(1);
                badge = (TextView) v.getChildAt(2);
            }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout box = Ui.row(c, 5);
            Ui.pad(box, 10, 8, 8, 8);
            box.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
            TextView label = Ui.text(c, "", 13, Ui.DIM, false);
            label.setMaxLines(2);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            box.addView(label, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView goodBadge = Ui.text(c, "", 9, Ui.OK, true);
            goodBadge.setPadding(Ui.dp(c, 4), Ui.dp(c, 1), Ui.dp(c, 4), Ui.dp(c, 1));
            goodBadge.setBackground(Ui.shape(0x2222C55E, 5, c, 0x5522C55E, 1));
            goodBadge.setVisibility(View.GONE);
            box.addView(goodBadge);
            TextView badge = Ui.text(c, "", 9, Ui.DANGER, true);
            badge.setPadding(Ui.dp(c, 4), Ui.dp(c, 1), Ui.dp(c, 4), Ui.dp(c, 1));
            badge.setBackground(Ui.shape(0x22FF8A94, 5, c, 0x55FF8A94, 1));
            badge.setVisibility(View.GONE);
            box.addView(badge);
            Ui.focusable(box);
            final H holder = new H(box);
            // Listeners are installed once per holder; the position is read on use.
            Ui.pressIndexed(box, holder, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < categories.size()) folders.activate(pos);
                }
            }, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos < categories.size() && landAt(pos) == null) showCategoryActions(categories.get(pos));
                }
            });
            return holder;
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Models.Category cat = categories.get(position);
            VodFilter.Folder land = landAt(position);
            boolean open = land != null && land.id.equals(openLand);
            boolean on = cat.id.equals(catId) || land != null && !open && land.id.equals(landOf(catId));
            boolean inside = land == null && !lands.isEmpty() && !cat.id.isEmpty();
            holder.label.setText(land == null ? cat.name : (open ? "▾  " : "▸  ") + cat.name + "  ·  " + land.cats.size());
            holder.label.setPadding(Ui.dp(c, inside ? 16 : 0), 0, 0, 0);
            holder.label.setTextColor(on || land != null ? Ui.TEXT : Ui.DIM);
            holder.box.setSelected(on);
            holder.box.setBackground(Ui.stateBg(c, 0x00000000,
                    Ui.alpha(Ui.accent(c), 0x40), 8, 0, 0));
            Integer good = categoryGood.get(cat.id);
            if (good != null && good > 0 && !cat.id.isEmpty()) {
                holder.goodBadge.setText(String.valueOf(good));
                holder.goodBadge.setVisibility(View.VISIBLE);
            } else {
                holder.goodBadge.setVisibility(View.GONE);
            }
            Integer sick = categoryHealth.get(cat.id);
            if (sick != null && sick > 0 && !cat.id.isEmpty()) {
                holder.badge.setText(String.valueOf(sick));
                holder.badge.setVisibility(View.VISIBLE);
            } else {
                holder.badge.setVisibility(View.GONE);
            }
        }

        @Override public int getItemCount() { return categories.size(); }
    }

    /* ---------------- guide ---------------- */

    /** One programme in the guide row. */
    private static final class Cell extends LinearLayout {
        static final int PAST = 0, NOW = 1, LATER = 2;
        final int look;
        final TextView title, time, replay;

        Cell(Context c, int look) {
            super(c);
            this.look = look;
            boolean isNow = look == NOW, past = look == PAST;
            setOrientation(VERTICAL);
            Ui.pad(this, 5, 6, 5, 5);
            setBackground(isNow
                    ? Ui.stateBg(c, Ui.alpha(Ui.accent(c), 0x30), Ui.CARD_FOCUS, 7, Ui.accent(c), 1)
                    : Ui.stateBg(c, past ? 0x14000000 : Ui.CARD, Ui.CARD_FOCUS, 7, Ui.LINE, 1));
            title = Ui.text(c, "", 11, past ? Ui.DIM : Ui.TEXT, isNow);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            addView(title);
            time = Ui.text(c, "", 10, isNow ? Ui.accent(c) : Ui.DIM, false);
            time.setSingleLine(true);
            addView(time);
            replay = Ui.text(c, "↺", 10, Ui.WARN, true);
            addView(replay);
            Ui.focusable(this);
        }
    }

    private class GuideAdapter extends RecyclerView.Adapter<GuideAdapter.H> {
        /** Favourite ids, rebuilt lazily after any data change (not per bound row). */
        private java.util.Set<String> favIds = new java.util.HashSet<>();
        private java.util.Map<String, String> ownNumbers = new HashMap<>();
        private boolean favDirty = true;

        {
            registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
                @Override public void onChanged() { favDirty = true; }
                @Override public void onItemRangeChanged(int s, int n) { favDirty = true; }
                @Override public void onItemRangeInserted(int s, int n) { favDirty = true; }
                @Override public void onItemRangeRemoved(int s, int n) { favDirty = true; }
            });
        }

        private void readFavourites() {
            if (!favDirty) return;
            favDirty = false;
            ownNumbers = App.get().store.ownNumbers();
            try { favIds = App.get().store.favoriteIds("live"); }
            catch (Exception ignored) { favIds = new java.util.HashSet<>(); }
        }

        class H extends RecyclerView.ViewHolder {
            final LinearLayout box, left, strip;
            final TextView num, name, sub, star;
            final LogoView logo;
            final View dot;
            /** Channel id + content signature of the current strip (skip identical rebuilds). */
            String stripSig;
            H(LinearLayout v) {
                super(v);
                box = v;
                left = (LinearLayout) v.getChildAt(0);
                num = (TextView) left.getChildAt(0);
                logo = (LogoView) left.getChildAt(1);
                LinearLayout col = (LinearLayout) left.getChildAt(2);
                name = (TextView) col.getChildAt(0);
                sub = (TextView) col.getChildAt(1);
                dot = left.getChildAt(3);
                star = (TextView) left.getChildAt(4);
                strip = (LinearLayout) v.getChildAt(1);
            }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout row = Ui.row(c, 0);
            Ui.pad(row, 0, 2, 0, 2);
            row.setMinimumHeight(Ui.dp(c, 54));

            LinearLayout left = Ui.row(c, 5);
            Ui.pad(left, 8, 4, 8, 4);
            left.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 0, 0, 0));
            TextView num = Ui.text(c, "", 9, Ui.DIM, true);
            num.setGravity(Gravity.CENTER);
            left.addView(num, new LinearLayout.LayoutParams(
                    Ui.dp(c, 22), ViewGroup.LayoutParams.WRAP_CONTENT));
            LogoView logo = new LogoView(c, 40, 28, 5);
            left.addView(logo, new LinearLayout.LayoutParams(
                    Ui.dp(c, 40), Ui.dp(c, 28)));
            LinearLayout col = Ui.col(c);
            // Two lines: the end of the name ("FHD", "4K") is what tells the variants apart.
            TextView name = Ui.text(c, "", 12, Ui.TEXT, true);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = Ui.text(c, "", 9, Ui.DIM, false);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name);
            col.addView(sub);
            left.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            View dot = new View(c);
            dot.setBackground(Ui.shape(0xFF5E6B80, 99, c, 0, 0));
            left.addView(dot, new LinearLayout.LayoutParams(
                    Ui.dp(c, 7), Ui.dp(c, 7)));
            TextView star = Ui.text(c, "★", 11, 0x33FFFFFF, true);
            star.setPadding(Ui.dp(c, 3), 0, Ui.dp(c, 1), 0);
            // Touch only: on a remote LEFT from the first programme must land on the channel
            // name, and OK must not toggle the favourite by mistake (use the channel menu).
            star.setClickable(true);
            star.setFocusable(false);
            left.addView(star);
            row.addView(left, new LinearLayout.LayoutParams(
                    Ui.dp(c, labelWidth()), ViewGroup.LayoutParams.MATCH_PARENT));

            LinearLayout strip = Ui.row(c, 0);
            strip.setClipChildren(false);
            row.addView(strip, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

            Ui.focusable(left);
            final H holder = new H(row);
            // Installed once per holder (not per bind): the channel is looked up by position.
            Ui.pressIndexed(holder.star, holder, new Ui.IntCallback() {
                @Override public void run(int pos) {
                    if (pos >= channels.size()) return;
                    try {
                        App.get().store.toggleFavorite("live", channels.get(pos).id);
                    } catch (Exception ignored) {}
                    Ui.redrawList(root, guide, guideAdapter);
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
            return holder;
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Models.Channel ch = channels.get(position);
            readFavourites();
            String own = ownNumbers.get(ch.id);
            holder.num.setText(own != null ? own : ch.num == null || ch.num.isEmpty()
                    ? String.valueOf(position + 1) : ch.num);
            holder.num.setTextColor(own != null ? Ui.accent(c) : Ui.DIM);
            holder.name.setText(ch.name);
            holder.logo.setImage(ch.logo, ch.name);
            String cat = catNames.get(ch.group);
            holder.sub.setText(cat == null || cat.isEmpty() ? Lang.t("Live TV") : cat);

            HealthTest ht = HealthTest.get(c);
            HealthTest.Result hr = ht.isLoaded() ? ht.get(ch.id) : null;
            ((android.graphics.drawable.GradientDrawable) holder.dot.getBackground())
                    .setColor(Ui.healthColor(hr == null ? "" : hr.state));
            boolean fav = favIds.contains(ch.id);
            holder.star.setTextColor(fav ? Ui.accent(c) : 0x33FFFFFF);

            long now = System.currentTimeMillis();
            Epg epg = App.get().epg;
            List<Models.Program> progs = new ArrayList<>();
            if (epg.isLoaded()) {
                progs.addAll(epg.between(ch, windowStart, windowStart + WINDOW_MS));
            }
            String sig = stripSignature(ch, progs, now);
            if (sig.equals(holder.stripSig) && holder.strip.getChildCount() > 0) return;
            // Remember which programme cell had focus so it survives the rebuild.
            long focusTime = Long.MIN_VALUE;
            boolean sameChannel = holder.stripSig != null
                    && holder.stripSig.startsWith(ch.id + "|");
            if (sameChannel && holder.strip.hasFocus()) {
                View f = holder.strip.getFocusedChild();
                if (f != null && f.getTag() instanceof Long) focusTime = (Long) f.getTag();
            }
            holder.stripSig = sig;
            for (int i = 0; i < holder.strip.getChildCount(); i++) {
                if (holder.strip.getChildAt(i) instanceof Cell) {
                    Cell old = (Cell) holder.strip.getChildAt(i);
                    spare.get(old.look).add(old);
                }
            }
            holder.strip.removeAllViews();
            try {
                buildStrip(holder, ch, progs, now);
            } finally {
                if (focusTime != Long.MIN_VALUE) restoreStripFocus(holder.strip, focusTime);
            }
        }

        /** Same signature ⇒ the strip would look identical, so it is not rebuilt. */
        private String stripSignature(Models.Channel ch, List<Models.Program> progs, long now) {
            long windowEnd = windowStart + WINDOW_MS;
            StringBuilder b = new StringBuilder(ch.id).append('|').append(windowStart)
                    .append('|').append(ch.archive ? 'a' : '-')
                    .append(now >= windowStart && now < windowEnd ? 'w' : '-');
            for (Models.Program p : progs) {
                int state = p.end <= now ? 0 : (p.isNow(now) ? 1 : 2);
                b.append('|').append(p.start).append(',').append(p.end).append(',')
                        .append(state).append(',').append(p.title == null ? 0 : p.title.hashCode());
            }
            return b.toString();
        }

        /** Focuses the cell covering {@code time} (cells are tagged with their start). */
        private void restoreStripFocus(LinearLayout strip, long time) {
            View best = null;
            for (int i = 0; i < strip.getChildCount(); i++) {
                View v = strip.getChildAt(i);
                if (!v.isFocusable()) continue;
                if (best == null) best = v;
                Object t = v.getTag();
                if (t instanceof Long && (Long) t <= time) best = v;
            }
            if (best == null || best.requestFocus()) return;
            // Not attached yet (rebinding during layout): try once more afterwards.
            final View target = best;
            strip.post(new Runnable() {
                @Override public void run() {
                    View f = target.getRootView() == null ? null : target.getRootView().findFocus();
                    if (target.isAttachedToWindow() && (f == null || !(f.getParent() instanceof LinearLayout
                            && f.getParent() == target.getParent()))) target.requestFocus();
                }
            });
        }

        /** Cells of rows that scrolled away, per look: a new row costs texts instead of twenty new views. */
        private final List<java.util.ArrayDeque<Cell>> spare = java.util.Arrays.asList(
                new java.util.ArrayDeque<Cell>(), new java.util.ArrayDeque<Cell>(), new java.util.ArrayDeque<Cell>());

        private Cell cell(int look) {
            Cell cell = spare.get(look).poll();
            return cell != null ? cell : new Cell(c, look);
        }

        private void buildStrip(final H holder, final Models.Channel ch,
                                List<Models.Program> progs, long now) {

            if (progs.isEmpty()) {
                for (int i = 0; i < 6; i++) {
                    boolean first = i == 0;
                    LinearLayout cell = gapCell(ch, first);
                    if (first) {
                        cell.setTag(windowStart);
                        cell.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) { play(ch); }
                        });
                    }
                    holder.strip.addView(cell, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.MATCH_PARENT, 30));
                }
                return;
            }

            long cursor = windowStart;
            long windowEnd = windowStart + WINDOW_MS;
            for (Models.Program p : progs) {
                if (p.start > cursor) {
                    addGap(holder.strip, ch, cursor, Math.min(p.start, windowEnd), now);
                    cursor = Math.min(p.start, windowEnd);
                }
                long start = Math.max(Math.max(p.start, windowStart), cursor);
                long end = Math.min(p.end, windowEnd);
                if (end <= start) continue;
                float weight = (end - start) / 60000f;
                boolean isNow = p.isNow(now);
                boolean past = p.end <= now;

                final Models.Program program = p;
                Cell cell = cell(isNow ? Cell.NOW : past ? Cell.PAST : Cell.LATER);
                cell.title.setText(p.title);
                cell.time.setText(Util.hm(p.start));
                cell.replay.setVisibility(ch.archive && past ? View.VISIBLE : View.GONE);
                cell.setTag(start);
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showProgramInfo(ch, program);
                    }
                });
                holder.strip.addView(cell, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1f, weight)));
                cursor = Math.max(cursor, end);
            }
            if (cursor < windowEnd) addGap(holder.strip, ch, cursor, windowEnd, now);
        }

        private void showProgramInfo(final Models.Channel ch, final Models.Program p) {
            boolean now = p.isNow(System.currentTimeMillis());
            String meta = Util.hm(p.start) + "–" + Util.hm(p.end) + (now ? Lang.t("  ·  NOW") : "");
            String body = p.desc == null ? "" : p.desc.trim();
            if (body.isEmpty()) body = Lang.t("No programme description.");
            body = body + Lang.t("\n\nChannel: ") + ch.name;
            boolean replay = p.end <= System.currentTimeMillis() && ch.archive;
            if (replay) {
                Dialogs.details(c, p.title, meta, body,
                        Lang.t("Play from the start"), new Runnable() {
                            @Override public void run() { Archive.play(c, ch, p); }
                        },
                        Lang.t("Play the channel"), new Runnable() {
                            @Override public void run() { play(ch); }
                        });
            } else {
                Dialogs.details(c, p.title, meta, body,
                        Lang.t("Play the channel"), new Runnable() {
                            @Override public void run() { play(ch); }
                        }, null, null);
            }
        }

        private void addGap(LinearLayout strip, final Models.Channel ch,
                            long from, long to, long now) {
            if (to <= from) return;
            boolean active = now >= from && now < to;
            LinearLayout cell = gapCell(ch, false);
            if (active) {
                cell.setBackground(Ui.stateBg(c, Ui.alpha(Ui.accent(c), 0x18), Ui.CARD_FOCUS,
                        7, Ui.LINE, 1));
            }
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { play(ch); }
            });
            Ui.focusable(cell);
            cell.setTag(from);
            float weight = (to - from) / 60000f;
            strip.addView(cell, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, Math.max(2f, weight)));
        }

        private LinearLayout gapCell(final Models.Channel ch, boolean first) {
            LinearLayout cell = Ui.col(c);
            Ui.pad(cell, 5, 6, 5, 5);
            cell.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 7, Ui.LINE, 1));
            TextView title = Ui.text(c, Lang.t("No information"), 9, Ui.DIM, false);
            title.setSingleLine(true);
            cell.addView(title);
            if (first) {
                TextView hint = Ui.text(c, Lang.t("OK = play the channel"), 8, Ui.DIM, false);
                cell.addView(hint);
                Ui.focusable(cell);
            }
            return cell;
        }

        @Override public int getItemCount() { return channels.size(); }
    }
}
