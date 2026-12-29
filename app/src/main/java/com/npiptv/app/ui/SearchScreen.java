package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.FootballFeed;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fast text search across live, movies and series. */
public class SearchScreen implements Screen {
    private final Context c;
    private final LinearLayout root;
    private final EditText input;
    private final RecyclerView results;
    private final TextView status;
    private final TextView chipAll, chipLive, chipMovies, chipSeries;

    private final List<Row> rows = new ArrayList<>();

    private ResultAdapter adapter;
    private String filter = "all";
    private volatile int searchToken; // read from the bg job to stop stale scans
    private boolean first = true;
    private final Map<String, String> catNames = new java.util.concurrent.ConcurrentHashMap<>();
    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable searchRunnable = new Runnable() {
        @Override public void run() { runSearch(input.getText().toString().trim()); }
    };

    private static class Row {
        String type;
        String title;
        String sub;
        String logo;
        Object ref;
    }

    public SearchScreen(Context c) {
        this.c = c;
        root = Ui.col(c);
        // ShellView caches the screen and only detaches its view when another section opens.
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) { onPause(); }
        });
        root.setBackgroundColor(Ui.BG);

        LinearLayout head = Ui.row(c, 14);
        Ui.pad(head, 28, 22, 28, 10);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.icon(c, R.drawable.ic_search, 20, Ui.accent(c)));
        head.addView(Ui.text(c, Lang.t("Search"), 26, Ui.TEXT, true));
        status = Ui.text(c, "", 12, Ui.DIM, false);
        head.addView(status);
        root.addView(head);

        LinearLayout searchRow = Ui.row(c, 12);
        Ui.pad(searchRow, 28, 6, 28, 10);
        input = new EditText(c);
        input.setImeOptions(Ui.IME_SEARCH);
        input.setHint(Lang.t("Search channel, movie, series or match…"));
        input.setHintTextColor(Ui.DIM);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(17);
        input.setSingleLine(true);
        input.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 10, Ui.LINE, 1));
        input.setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10));
        searchRow.addView(input, new LinearLayout.LayoutParams(0, Ui.dp(c, 50), 1));
        root.addView(searchRow);

        LinearLayout chips = Ui.row(c, 8);
        Ui.pad(chips, 28, 0, 28, 10);
        chipAll = chip(Lang.t("All"), "all");
        chipLive = chip(Lang.t("Live TV"), "live");
        chipMovies = chip(Lang.t("Movies"), "movies");
        chipSeries = chip(Lang.t("Series"), "series");
        chips.addView(chipAll);
        chips.addView(chipLive);
        chips.addView(chipMovies);
        chips.addView(chipSeries);
        root.addView(chips);

        results = new RecyclerView(c);
        results.setLayoutManager(Ui.list(c));
        Busy.placeholders(results, status);
        results.setHasFixedSize(true);
        results.setClipToPadding(false);
        results.setPadding(Ui.dp(c, 28), Ui.dp(c, 4), Ui.dp(c, 28), Ui.dp(c, 24));
        root.addView(results, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) {
                h.removeCallbacks(searchRunnable);
                h.postDelayed(searchRunnable, 260);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                        c.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
                return true;
            }
        });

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
                runSearch(input.getText().toString().trim());
            }
        });
        return t;
    }

    private void selectChip(String id) {
        filter = id;
        chipAll.setSelected("all".equals(id));
        chipLive.setSelected("live".equals(id));
        chipMovies.setSelected("movies".equals(id));
        chipSeries.setSelected("series".equals(id));
        chipAll.setBackground(bgFor("all".equals(id)));
        chipLive.setBackground(bgFor("live".equals(id)));
        chipMovies.setBackground(bgFor("movies".equals(id)));
        chipSeries.setBackground(bgFor("series".equals(id)));
        chipAll.setTextColor("all".equals(id) ? Ui.TEXT : Ui.DIM);
        chipLive.setTextColor("live".equals(id) ? Ui.TEXT : Ui.DIM);
        chipMovies.setTextColor("movies".equals(id) ? Ui.TEXT : Ui.DIM);
        chipSeries.setTextColor("series".equals(id) ? Ui.TEXT : Ui.DIM);
    }

    private android.graphics.drawable.Drawable bgFor(boolean on) {
        return on ? Ui.ringBg(c, Ui.alpha(Ui.accent(c), 0x33), Ui.CARD_FOCUS, 9, Ui.accent(c))
                : Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1);
    }

    @Override public View view() { return root; }

    @Override public View start() { return input; }

    @Override public void onResume() {
        if (first) {
            first = false;
            status.setText(Lang.t("Search channels, movies, series or matches"));
            input.requestFocus();
        }
        if (interrupted) {
            interrupted = false;
            String q = input.getText().toString().trim();
            if (!q.isEmpty()) runSearch(q);
        }
    }

    /** The search was stopped by {@link #onPause} and is rerun when the screen returns. */
    private boolean interrupted;

    /**
     * The screen left view (other section, app in background): stop the running search,
     * the watchdog and the auto-retry polling, and bump the token so no late answer
     * writes into the cached screen.
     */
    public void onPause() {
        boolean pending = retryQuery != null || (run != null && !allFinished(run));
        searchToken++;
        h.removeCallbacks(searchRunnable);
        h.removeCallbacks(ticker);
        h.removeCallbacks(watchdog);
        h.removeCallbacks(retryPoll);
        retryQuery = null;
        autoRetries = 0;
        if (pending) interrupted = true;
    }

    @Override public boolean onBack() {
        if (!input.getText().toString().isEmpty()) {
            // Move focus to the field before the list empties, otherwise the
            // removed result row hands focus to the nav column ("Hem").
            if (!input.hasFocus()) input.requestFocus();
            input.setText("");
            return true;
        }
        return false;
    }

    private boolean catsComplete;

    private synchronized void ensureCategories(Source source) {
        if (catsComplete) return;
        boolean all = true;   // a kind that failed is asked again: parental control needs its names
        try {
            for (Models.Category cat : source.liveCategories()) {
                catNames.put("live:" + cat.id, cat.name);
            }
        } catch (Exception e) { all = false; }
        try {
            for (Models.Category cat : source.movieCategories()) {
                catNames.put("movies:" + cat.id, cat.name);
            }
        } catch (Exception e) { all = false; }
        try {
            for (Models.Category cat : source.seriesCategories()) {
                catNames.put("series:" + cat.id, cat.name);
            }
        } catch (Exception e) { all = false; }
        catsComplete = all;
    }

    private boolean visible(String kind, String id, String group, String name,
                            Set<String> hidden, Map<String, String> hiddenCats,
                            boolean parental) {
        if (hidden.contains(id)) return false;
        if (hiddenCats.containsKey(group)) return false;
        String cat = catNames.get(kind + ":" + group);
        if (cat == null) cat = "";
        if (!cat.isEmpty() && hiddenCats.containsKey(cat)) return false;
        if (parental && Util.isAdult(cat)) return false;
        // Group/category filters deliberately do NOT apply: search covers every group.
        return true;
    }

    /** "  ·  Gruppnamn" for the sub line, or "" when the group is unknown. */
    private String groupSuffix(String kind, String group) {
        String cat = group == null ? null : catNames.get(kind + ":" + group);
        return cat == null || cat.trim().isEmpty() ? "" : "  ·  " + cat.trim();
    }

    private static final int FETCH = 240;
    private static final int SHOW = 120;

    /** Search kinds in display order (matches are put before them). */
    private static final String[] KINDS = {"live", "movies", "series"};
    private static final String[] KIND_LABEL = {Lang.t("channels##kind"), Lang.t("movies##kind"), Lang.t("series##kind")};

    /**
     * Own pool: one worker per kind plus the dispatcher, so live/movies/series scan in
     * parallel, never queue behind page loads on App.bg and never occupy App.bg (imports
     * and screen loads keep running while a search scans).
     */
    private static final java.util.concurrent.ExecutorService SEARCH_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(4, new java.util.concurrent.ThreadFactory() {
                private int n;
                @Override public synchronized Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "search-" + (++n));
                    t.setDaemon(true);
                    return t;
                }
            });

    /** State of the running search; written by workers, read by the UI ticker. */
    private static final class Run {
        final int token;
        final String q;
        final boolean[] active = new boolean[3];
        final int[] done = new int[3];
        final int[] total = new int[3];
        final boolean[] finished = new boolean[3];
        /** Kind whose catalogue is still being imported (searched what exists). */
        final boolean[] loading = new boolean[3];
        final String[] error = new String[3];
        /** Import of the kind failed: "" = empty catalogue, else the import error. */
        final String[] importError = new String[3];
        boolean timedOut;
        /** Category names are loaded (parental/hidden-group filtering may run). */
        final java.util.concurrent.CountDownLatch cats = new java.util.concurrent.CountDownLatch(1);
        final List<List<Row>> parts = new ArrayList<>();
        List<Row> matches = new ArrayList<>();
        Run(int token, String q) {
            this.token = token;
            this.q = q;
            for (int i = 0; i < 3; i++) parts.add(new ArrayList<Row>());
        }
    }

    private Run run;
    private static final long TICK_MS = 250;
    /** A search that is not done after this is stopped and shows what it has. */
    private static final long WATCHDOG_MS = 20_000L;
    private static final long RETRY_POLL_MS = 3_000L;
    private static final int MAX_AUTO_RETRIES = 3;
    private String retryQuery;
    private int autoRetries;
    private long retryUntil;

    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            Run r = run;
            if (r == null || r.token != searchToken || allFinished(r)) return;
            Source s = App.get().source;
            for (int i = 0; i < 3; i++) {
                // Still downloading/importing the catalogue: say so (and retry) instead of "no answer".
                if (s != null && r.active[i] && !r.finished[i] && s.catalogLoading(KINDS[i])) r.loading[i] = true;
            }
            r.timedOut = true;
            searchToken++;            // stale: workers stop at their next cancelled() check
            h.removeCallbacks(ticker);
            publish(r);
        }
    };

    /** Re-runs the same query once the catalogue import it waited for is done. */
    private final Runnable retryPoll = new Runnable() {
        @Override public void run() {
            Run r = run;
            if (!root.isShown()) { onPause(); return; }
            if (r == null || retryQuery == null || !retryQuery.equals(r.q)) return;
            if (!retryQuery.equals(input.getText().toString().trim())) return;
            Source s = App.get().source;
            if (s == null) return;
            boolean busy = false;
            for (int i = 0; i < 3; i++) if (r.loading[i] && s.catalogLoading(KINDS[i])) busy = true;
            if (busy && System.currentTimeMillis() < retryUntil) {
                h.postDelayed(this, RETRY_POLL_MS);
                return;
            }
            if (busy) { retryQuery = null; autoRetries = MAX_AUTO_RETRIES; publish(r); return; }   // gave up waiting
            autoRetries++;
            runSearch(retryQuery, true);
        }
    };
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            Run r = run;
            if (r == null || r.token != searchToken) return;
            if (allFinished(r)) return;
            status.setText(progressText(r));
            h.postDelayed(this, TICK_MS);
        }
    };

    private static boolean allFinished(Run r) {
        if (r.timedOut) return true;
        for (int i = 0; i < 3; i++) if (r.active[i] && !r.finished[i]) return false;
        return true;
    }

    /** "Söker kanaler 400 / 900 · filmer 3 200 / 21 400 · serier klart" */
    private static String progressText(Run r) {
        StringBuilder sb = new StringBuilder(Lang.t("Searching "));
        boolean first = true;
        synchronized (r) {
            for (int i = 0; i < 3; i++) {
                if (!r.active[i]) continue;
                if (!first) sb.append(" · ");
                first = false;
                sb.append(KIND_LABEL[i]).append(' ');
                if (r.finished[i]) sb.append(Lang.t("done"));
                else if (r.total[i] <= 0) sb.append('…');
                else sb.append(fmt(r.done[i])).append(" / ").append(fmt(r.total[i]));
            }
        }
        return sb.toString();
    }

    private static String fmt(int n) {
        String s = String.valueOf(n);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) sb.append('\u00a0');
            sb.append(s.charAt(i));
        }
        return sb.toString();
    }

    private void runSearch(final String q) { runSearch(q, false); }

    private void runSearch(final String q, boolean autoRetry) {
        final int token = ++searchToken;
        h.removeCallbacks(ticker);
        h.removeCallbacks(watchdog);
        h.removeCallbacks(retryPoll);
        if (!autoRetry || !q.equals(retryQuery)) { retryQuery = null; autoRetries = 0; }
        if (q.isEmpty()) {
            run = null;
            if (results.hasFocus()) input.requestFocus();
            rows.clear();
            if (adapter != null) adapter.notifyDataSetChanged();
            status.setText(Lang.t("Search channels, movies, series or matches"));
            return;
        }
        status.setText(Lang.t("Searching…"));
        final App app = App.get();
        final Source source = app.source;
        if (source == null) { run = null; status.setText(Lang.t("No account")); return; }
        final Run r = new Run(token, q);
        for (int i = 0; i < 3; i++) r.active[i] = "all".equals(filter) || KINDS[i].equals(filter);
        final boolean withMatches = "all".equals(filter);
        run = r;
        // Old results stay on screen until the first new part arrives (no flicker).
        // Dispatcher on SEARCH_POOL too: a busy App.bg can never hold the search back.
        SEARCH_POOL.execute(new Runnable() {
            @Override public void run() {
                if (token != searchToken) { r.cats.countDown(); return; }
                final Filter f = new Filter(app);
                // Workers scan first; category names (a network call on a cold cache)
                // load here in parallel and are awaited only before filtering.
                for (int i = 0; i < 3; i++) {
                    if (!r.active[i]) continue;
                    final int idx = i;
                    SEARCH_POOL.execute(new Runnable() {
                        @Override public void run() { searchKind(source, r, idx, f); }
                    });
                }
                try { ensureCategories(source); } catch (Throwable ignored) {
                } finally { r.cats.countDown(); }
                if (token != searchToken) return;
                if (withMatches) {
                    List<Row> hits = new ArrayList<>();
                    try {
                        for (FootballFeed.Match m : FootballFeed.get(c).searchMatches(q, 10)) {
                            Row row = new Row();
                            row.type = "match";
                            row.title = m.title;
                            StringBuilder sub = new StringBuilder(Util.hm(m.start));
                            if (m.league != null && !m.league.isEmpty()) sub.append("  ·  ").append(m.league);
                            if (m.broadcasterLabel != null && !m.broadcasterLabel.isEmpty()) {
                                sub.append("  ·  TV: ").append(m.broadcasterLabel);
                            }
                            row.sub = sub.toString();
                            row.ref = m;
                            hits.add(row);
                        }
                    } catch (Exception ignored) {}
                    final List<Row> fh = hits;
                    app.ui(new Runnable() {
                        @Override public void run() {
                            if (token != searchToken) return;
                            r.matches = fh;
                            publish(r);
                        }
                    });
                }
            }
        });
        h.postDelayed(ticker, TICK_MS);
        h.postDelayed(watchdog, WATCHDOG_MS);
    }

    /** Hidden/parental rules, read once per search on a background thread. */
    private static final class Filter {
        boolean parental;
        Map<String, String> hiddenCats = new HashMap<>();
        Set<String> hiddenLive = new java.util.HashSet<>(), hiddenMovies = new java.util.HashSet<>(),
                hiddenSeries = new java.util.HashSet<>();
        Filter(App app) {
            try {
                parental = app.store.parentalEnabled();
                hiddenCats = app.store.hidden("cat");
                hiddenLive = app.store.hidden("live").keySet();
                hiddenMovies = app.store.hidden("movie").keySet();
                hiddenSeries = app.store.hidden("series").keySet();
            } catch (Exception ignored) {}
        }
    }

    /** Runs on SEARCH_POOL: one kind. */
    private void searchKind(Source source, final Run r, final int idx, Filter f) {
        final int token = r.token;
        Source.SearchProgress p = new Source.SearchProgress() {
            @Override public void onProgress(int done, int total) {
                synchronized (r) { r.done[idx] = done; r.total[idx] = total; }
            }
            @Override public boolean cancelled() { return token != searchToken; }
            @Override public void onCatalogLoading() { r.loading[idx] = true; }
        };
        List<Row> out = new ArrayList<>();
        try {
            if (token != searchToken) return;
            int n = 0;
            if (idx == 0) {
                List<Models.Channel> foundChannel = source.searchLive(r.q, FETCH, null, p);
                if (!awaitCats(r)) return;
                for (Models.Channel ch : foundChannel) {
                    if (!visible("live", ch.id, ch.group, ch.name, f.hiddenLive, f.hiddenCats, f.parental)) continue;
                    Row row = new Row();
                    row.type = "live";
                    row.title = ch.name;
                    row.sub = Lang.t("Live TV") + (ch.num == null || ch.num.isEmpty() ? "" : Lang.t("  ·  Channel ") + ch.num)
                            + groupSuffix("live", ch.group);
                    row.logo = ch.logo;
                    row.ref = ch;
                    out.add(row);
                    if (++n >= SHOW) break;
                }
            } else if (idx == 1) {
                List<Models.Movie> foundMovie = source.searchMovies(r.q, FETCH, null, p);
                if (!awaitCats(r)) return;
                for (Models.Movie m : foundMovie) {
                    if (!visible("movies", m.id, m.group, m.name, f.hiddenMovies, f.hiddenCats, f.parental)) continue;
                    Row row = new Row();
                    row.type = "movies";
                    row.title = m.name;
                    row.sub = Lang.t("Movie") + (m.rating == null || m.rating.isEmpty() ? "" : "  ·  ★ " + m.rating)
                            + groupSuffix("movies", m.group);
                    row.logo = m.poster;
                    row.ref = m;
                    out.add(row);
                    if (++n >= SHOW) break;
                }
            } else {
                List<Models.Series> foundSeries = source.searchSeries(r.q, FETCH, null, p);
                if (!awaitCats(r)) return;
                for (Models.Series ser : foundSeries) {
                    if (!visible("series", ser.id, ser.group, ser.name, f.hiddenSeries, f.hiddenCats, f.parental)) continue;
                    Row row = new Row();
                    row.type = "series";
                    row.title = ser.name;
                    row.sub = Lang.t("Series##one") + (ser.rating == null || ser.rating.isEmpty() ? "" : "  ·  ★ " + ser.rating)
                            + groupSuffix("series", ser.group);
                    row.logo = ser.poster;
                    row.ref = ser;
                    out.add(row);
                    if (++n >= SHOW) break;
                }
            }
        } catch (Throwable e) {
            String m = e.getMessage();
            r.error[idx] = m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
        } finally {
            final List<Row> fo = out;
            App.get().ui(new Runnable() {
                @Override public void run() {
                    if (token != searchToken) return;
                    r.parts.set(idx, fo);
                    synchronized (r) { r.finished[idx] = true; }
                    publish(r);
                }
            });
        }
    }

    /** Waits (while the search is current) until category names are loaded. */
    private boolean awaitCats(Run r) throws InterruptedException {
        while (!r.cats.await(250, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            if (r.token != searchToken) return false;
        }
        return r.token == searchToken;
    }

    /** UI thread: shows the parts found so far (matches, live, movies, series). */
    private void publish(Run r) {
        rows.clear();
        rows.addAll(r.matches);
        for (List<Row> part : r.parts) rows.addAll(part);
        if (adapter == null) {
            adapter = new ResultAdapter();
            results.setAdapter(adapter);
            results.addItemDecoration(new Space(0, 3));
        } else adapter.notifyDataSetChanged();
        if (allFinished(r)) {
            h.removeCallbacks(ticker);
            h.removeCallbacks(watchdog);
            Source s = App.get().source;
            for (int i = 0; i < 3; i++) {
                if (!r.loading[i] || s == null || s.catalogLoading(KINDS[i])) continue;
                // Not importing any more: a failed/empty import is reported, not "laddas".
                String err = s.catalogError(KINDS[i]);
                if (err != null) { r.loading[i] = false; r.importError[i] = err; }
            }
            status.setText(statusFor(r.q, rows) + notes(r, s, retriesLeft()));
            scheduleRetry(r);
        } else {
            status.setText(progressText(r));
        }
    }

    /** Extra status lines: catalogue still loading, errors, watchdog stop. */
    private boolean retriesLeft() { return autoRetries < MAX_AUTO_RETRIES; }

    private static String notes(Run r, Source s, boolean retriesLeft) {
        StringBuilder sb = new StringBuilder();
        List<String> loading = new ArrayList<>(), ready = new ArrayList<>(), failed = new ArrayList<>(),
                open = new ArrayList<>(), empty = new ArrayList<>(), importFailed = new ArrayList<>();
        String firstError = null, firstImportError = null;
        for (int i = 0; i < 3; i++) {
            if (!r.active[i]) continue;
            if (r.loading[i]) {
                if (s != null && s.catalogLoading(KINDS[i])) loading.add(KIND_LABEL[i]);
                else ready.add(KIND_LABEL[i]);   // import finished after the scan
            }
            if (r.importError[i] != null) {
                if (r.importError[i].isEmpty()) empty.add(KIND_LABEL[i]);
                else {
                    importFailed.add(KIND_LABEL[i]);
                    if (firstImportError == null) firstImportError = r.importError[i];
                }
            }
            if (r.error[i] != null) {
                failed.add(KIND_LABEL[i]);
                if (firstError == null) firstError = r.error[i];
            }
            if (r.timedOut && !r.finished[i] && !r.loading[i]) open.add(KIND_LABEL[i]);
        }
        if (!loading.isEmpty()) {
            sb.append(Lang.t("\nThe list is loading (")).append(join(loading)).append(") – ")
                    .append(retriesLeft ? Lang.t("search again in a while, or wait and the app searches again.")
                            : Lang.t("search again when it is done."));
        }
        if (!ready.isEmpty()) {
            sb.append(Lang.t("\nThe list (")).append(join(ready)).append(Lang.t(") has been updated – "))
                    .append(retriesLeft ? Lang.t("searching again shortly.") : Lang.t("search again for complete results."));
        }
        if (!importFailed.isEmpty()) {
            sb.append(Lang.t("\nImport failed (")).append(join(importFailed)).append("): ")
                    .append(firstImportError);
        }
        if (!empty.isEmpty()) {
            sb.append(Lang.t("\nEmpty list (")).append(join(empty)).append(Lang.t("): the provider sent nothing."));
        }
        if (!failed.isEmpty()) {
            sb.append(Lang.t("\nCould not search in ")).append(join(failed)).append(": ").append(firstError);
        }
        if (!open.isEmpty()) {
            sb.append(Lang.t("\nThe search was stopped after ")).append(WATCHDOG_MS / 1000)
                    .append(" s – ").append(join(open)).append(Lang.t(" did not answer (partial results are shown)."));
        }
        return sb.toString();
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    /** A kind searched an unimported catalogue: search again once its import is done. */
    private void scheduleRetry(Run r) {
        boolean any = false;
        for (int i = 0; i < 3; i++) if (r.active[i] && r.loading[i]) any = true;
        if (!any || autoRetries >= MAX_AUTO_RETRIES) return;
        retryQuery = r.q;
        retryUntil = System.currentTimeMillis() + 10 * 60 * 1000L;
        h.removeCallbacks(retryPoll);
        h.postDelayed(retryPoll, RETRY_POLL_MS);
    }

    private static String statusFor(String q, List<Row> list) {
        if (list.isEmpty()) {
            return Lang.t("No results for \"") + q + Lang.t("\"\nAll groups have been searched.");
        }
        int live = 0, movies = 0, series = 0, match = 0;
        for (Row r : list) {
            if ("live".equals(r.type)) live++;
            else if ("movies".equals(r.type)) movies++;
            else if ("series".equals(r.type)) series++;
            else match++;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(list.size()).append(list.size() == 1 ? Lang.t(" result") : Lang.n(list.size(), " results"));
        List<String> parts = new ArrayList<>();
        if (match > 0) parts.add(Lang.t("matches ") + match);
        if (live > 0) parts.add(Lang.t("channels##kind ") + live);
        if (movies > 0) parts.add(Lang.t("movies##kind ") + movies);
        if (series > 0) parts.add(Lang.t("series##kind ") + series);
        if (parts.size() > 1) {
            sb.append(" (");
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) sb.append(" · ");
                sb.append(parts.get(i));
            }
            sb.append(")");
        }
        return sb.toString();
    }

    private void open(Row r) {
        if ("match".equals(r.type)) {
            MatchActions.open(c, (FootballFeed.Match) r.ref, null);
            return;
        }
        if ("live".equals(r.type)) {
            Models.Channel ch = (Models.Channel) r.ref;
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
            it.origin = "search";
            try { App.get().store.addRecent(ch); } catch (Exception ignored) {}
            Players.open(c, it);
        } else if ("movies".equals(r.type)) {
            Models.Movie m = (Models.Movie) r.ref;
            Source s = App.get().source;
            if (s == null) return;
            Players.Item it = new Players.Item();
            it.url = s.movieUrl(m);
            it.title = m.name;
            it.logo = m.poster;
            it.key = "vod:" + m.id;
            it.type = "vod";
            it.id = m.id;
            it.ext = m.ext;
            try {
                Models.Progress p = App.get().store.progress(it.key);
                if (p != null && App.get().store.resumeEnabled()) it.startAt = p.position;
            } catch (Exception ignored) {}
            Players.open(c, it);
        } else {
            Openers.playSeries(c, (Models.Series) r.ref, new Openers.Status() {
                @Override public void set(String text) { status.setText(text); }
            });
        }
    }

    private void showActions(final Row r) {
        if (!"live".equals(r.type)) { open(r); return; }
        ChannelMenu.show(c, (Models.Channel) r.ref, new Runnable() {
            @Override public void run() { Ui.redrawList(root, results, adapter); }
        }, null);
    }

    private class ResultAdapter extends RecyclerView.Adapter<ResultAdapter.H> {
        class H extends RecyclerView.ViewHolder {
            final LinearLayout box;
            final LogoView logo;
            final TextView title, sub, kind;
            H(LinearLayout v) {
                super(v);
                box = v;
                logo = (LogoView) v.getChildAt(0);
                LinearLayout col = (LinearLayout) v.getChildAt(1);
                title = (TextView) col.getChildAt(0);
                sub = (TextView) col.getChildAt(1);
                kind = (TextView) v.getChildAt(2);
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
            row.addView(kind);
            Ui.focusable(row);
            return new H(row);
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Row r = rows.get(position);
            holder.title.setText(r.title);
            holder.sub.setText(r.sub);
            holder.logo.setImage(r.logo, r.title);
            holder.kind.setText("live".equals(r.type) ? Lang.t("LIVE TV")
                    : ("movies".equals(r.type) ? Lang.t("MOVIE")
                    : ("match".equals(r.type) ? "MATCH" : Lang.t("SERIES"))));
            Ui.press(holder.box, new Runnable() {
                @Override public void run() {
                    int pos = holder.getAdapterPosition();
                    if (pos >= 0 && pos < rows.size()) open(rows.get(pos));
                }
            }, new Runnable() {
                @Override public void run() {
                    int pos = holder.getAdapterPosition();
                    if (pos >= 0 && pos < rows.size()) showActions(rows.get(pos));
                }
            });
        }

        @Override public int getItemCount() { return rows.size(); }
    }
}
