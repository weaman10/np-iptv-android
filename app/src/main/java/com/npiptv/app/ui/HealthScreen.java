package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.data.MatchResolver;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;

import java.util.ArrayList;
import java.util.List;

/** Kanaltest – samma upplägg som i den gamla appen. */
public class HealthScreen implements Screen {
    public interface Listener { void close(); }

    private final Context c;
    private final Listener listener;
    private final LinearLayout root;
    private final TextView stateText, headerStatus, desc, empty;
    private final ProgressBar progress;
    private final TextView chipOk, chipSlow, chipBad, chipUnclear;
    private final TextView btnStart, btnPause, btnRetest, btnReset, btnClose, btnStream;
    private final TextView btnPing, btnTimeout, btnConc, btnCap;
    private final RecyclerView list;

    /** Stream ids selected for the test; channel objects are never kept for the whole list. */
    private final List<String> testIds = new ArrayList<>();
    private final List<Models.Channel> broken = new ArrayList<>();
    /** Channel objects of the broken ids only (resolved by id from the catalogue). */
    private final java.util.Map<String, Models.Channel> brokenById = new java.util.HashMap<>();
    /** Ids that are not in the catalogue (anymore): not asked for again. */
    private final java.util.Set<String> unresolvable = new java.util.HashSet<>();
    private final java.util.Map<String, String> catNames = new java.util.HashMap<>();
    private BrokenAdapter adapter;

    private final Handler h = new Handler(Looper.getMainLooper());
    private int ticks;
    private boolean first = true;
    private HealthTest.Counts cachedCounts;
    private long countVersion = -1;
    private long brokenVersion = -1;
    private int lastHidden = -1;
    private String lastFilter = "";
    private String lastPicked = "";
    private volatile int loadToken;
    private final List<Models.Category> catList = new ArrayList<>();
    private TextView btnGroups, lastTestView, btnStop;
    /** What the header says while no test runs. */
    private String headText = "";
    private boolean resolvingBroken;
    private boolean reloadOnResume;
    private boolean channelsLoading;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            // Not on screen: nothing to update, and onResume/attach restart the ticker.
            if (!root.isAttachedToWindow()) return;
            if (App.playerOpen) {
                h.postDelayed(this, 2000);
                return;
            }
            if (!HealthTest.get(c).isLoaded()) HealthTest.get(c).refresh();
            refresh();
            ticks++;
            if (ticks % 3 == 0) rebuildBroken();
            h.postDelayed(this, 800);
        }
    };

    private HealthTest.Counts counts() {
        HealthTest t = HealthTest.get(c);
        if (cachedCounts == null || countVersion != t.version()) {
            countVersion = t.version();
            cachedCounts = t.counts();
        }
        return cachedCounts;
    }

    public HealthScreen(Context c, Listener l) {
        this.c = c;
        this.listener = l;

        root = Ui.col(c);
        root.setBackgroundColor(Ui.BG);

        LinearLayout head = Ui.row(c, 12);
        Ui.pad(head, 28, 20, 28, 8);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.icon(c, R.drawable.ic_health, 20, Ui.accent(c)));
        head.addView(Ui.text(c, Lang.t("Channel test"), 26, Ui.TEXT, true));
        headerStatus = Ui.text(c, "", 12, Ui.DIM, false);
        headerStatus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (headerStatus.getText().toString().startsWith(Lang.t("Error"))
                        || headerStatus.getText().toString().startsWith(Lang.t("No account"))) {
                    loadChannels();
                }
            }
        });
        head.addView(headerStatus);
        root.addView(head);

        LinearLayout panel = Ui.col(c);
        panel.setBackground(Ui.shape(Ui.BG_SOFT, 14, c, Ui.LINE, 1));
        Ui.pad(panel, 22, 14, 22, 12);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = Ui.dp(c, 28);
        plp.rightMargin = Ui.dp(c, 28);
        root.addView(panel, plp);

        LinearLayout stateRow = Ui.row(c, 8);
        stateText = Ui.text(c, Lang.t("Not started"), 15, Ui.TEXT, true);
        stateRow.addView(stateText);
        panel.addView(stateRow);

        progress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.accent(c)));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 5));
        brp.topMargin = Ui.dp(c, 6);
        panel.addView(progress, brp);

        LinearLayout chips = Ui.row(c, 8);
        chips.setPadding(0, Ui.dp(c, 9), 0, 0);
        chipOk = chip(Lang.t("Working 0"), Ui.OK);
        chipSlow = chip(Lang.t("Slow 0"), Ui.WARN);
        chipBad = chip(Lang.t("Broken 0"), Ui.DANGER);
        chipUnclear = chip(Lang.t("Uncertain 0"), Ui.DIM);
        chips.addView(chipOk);
        chips.addView(chipSlow);
        chips.addView(chipBad);
        chips.addView(chipUnclear);
        panel.addView(chips);

        desc = Ui.text(c, "", 11, Ui.DIM, false);
        desc.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 4));
        panel.addView(desc);
        lastTestView = Ui.text(c, "", 11, Ui.DIM, true);
        lastTestView.setPadding(0, 0, 0, Ui.dp(c, 4));
        panel.addView(lastTestView);

        btnStart = action(Lang.t("Start the test"), true);
        btnPause = action(Lang.t("Pause"), false);
        btnStop = action(Lang.t("Cancel the test"), false);
        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                HealthTest.get(c).stop();
                refresh();
            }
        });
        btnRetest = action(Lang.t("Test broken again"), false);
        btnReset = action(Lang.t("Clear results"), false);
        btnClose = action(Lang.t("Close"), false);
        // Beside Pausa: on a one-stream account the test waits until the channel is closed.
        btnStream = action(Lang.t("Close the playing channel"), false);
        btnStream.setVisibility(View.GONE);
        btnStream.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                btnStart.requestFocus();
                MiniPlayer.stop();
                refresh();
            }
        });
        panel.addView(actionRow(btnStart, btnStream, btnPause, btnStop, btnRetest, btnReset, btnClose));

        btnPing = optionButton();
        btnPing.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !App.get().store.healthPing();
                App.get().store.setHealthPing(on);
                refresh();
                if (on) Dialogs.info(c, Lang.t("Ping only"), PING_INFO + Lang.t("\n\nTurn it off to check that the video really starts."));
            }
        });
        btnTimeout = optionButton();
        btnConc = optionButton();
        btnCap = optionButton();
        btnGroups = optionButton();
        btnGroups.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseGroups(); }
        });
        FlowRow options = new FlowRow(c, 8);
        options.addView(btnPing);
        options.addView(btnTimeout);
        options.addView(btnConc);
        options.addView(btnCap);
        options.addView(btnGroups);
        panel.addView(options);
        Ui.margins(options, 0, 8, 0, 0);

        LinearLayout listHead = Ui.row(c, 8);
        listHead.setPadding(Ui.dp(c, 28), Ui.dp(c, 16), Ui.dp(c, 28), Ui.dp(c, 6));
        listHead.addView(Ui.text(c, Lang.t("Broken and uncertain channels"), 17, Ui.TEXT, true));
        root.addView(listHead);

        frameList = new android.widget.FrameLayout(c);
        list = new RecyclerView(c);
        list.setLayoutManager(Ui.list(c));
        list.setHasFixedSize(true);
        list.setClipToPadding(false);
        list.setPadding(Ui.dp(c, 28), 0, Ui.dp(c, 28), Ui.dp(c, 20));
        frameList.addView(list, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        empty = Ui.text(c, Lang.t("No broken channels\nRun a test to find channels that do not start."),
                14, Ui.DIM, false);
        empty.setGravity(Gravity.CENTER);
        frameList.addView(empty, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(frameList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startTest(false); }
        });
        btnPause.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                HealthTest t = HealthTest.get(c);
                if (t.isPaused()) t.resume(); else t.pause();
                refresh();
            }
        });
        btnRetest.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startTest(true); }
        });
        btnReset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.confirm(c, Lang.t("Clear the test results"),
                        Lang.t("All results from the channel test will be removed."), new Runnable() {
                            @Override public void run() {
                                HealthTest.get(c).resetAll();
                                rebuildBroken();
                                refresh();
                            }
                        });
            }
        });
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { listener.close(); }
        });
        btnTimeout.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cycleTimeout(); }
        });
        btnConc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cycleConcurrency(); }
        });
        btnCap.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cycleCap(); }
        });

        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { startTicker(); }
            @Override public void onViewDetachedFromWindow(View v) {
                h.removeCallbacks(tick);
                // Leaving mid-read: cancel the batch loop (stale token) and redo on return.
                if (channelsLoading) {
                    loadToken++;
                    channelsLoading = false;
                    reloadOnResume = true;
                }
            }
        });

        refresh();
    }

    private final android.widget.FrameLayout frameList;

    private void startTicker() {
        h.removeCallbacks(tick);
        h.post(tick);
    }

    @Override public View view() { return root; }

    @Override public void onResume() {
        startTicker();
        if (first) { first = false; loadChannels(); return; }
        if (reloadOnResume) { reloadOnResume = false; loadChannels(); return; }
        HealthTest t = HealthTest.get(c);
        String filter = App.get().store.categoryFilter();
        int hidden = App.get().store.hiddenVersion();
        String pickedNow = String.valueOf(App.get().store.pickedGroups("live"));
        if (!filter.equals(lastFilter) || hidden != lastHidden || !pickedNow.equals(lastPicked)) {
            if (t.isRunning()) t.stop();
            loadChannels();
            return;
        }
        if (!t.isRunning()) t.refresh();
        refresh();
        rebuildBroken();
    }

    @Override public View start() { return btnStart; }

    @Override public boolean onBack() { return false; }

    private void loadChannels() {
        final Source s = App.get().source;
        if (s == null) { headerStatus.setText(headText = Lang.t("No account")); return; }
        final int token = ++loadToken;
        channelsLoading = true;
        headerStatus.setText(Lang.t("Loading groups…##busy"));
        App.get().bg(new App.Job<List<Models.Category>>() {
            @Override public List<Models.Category> run() throws Exception { return s.liveCategories(); }
        }, new App.Done<List<Models.Category>>() {
            @Override public void done(List<Models.Category> value, Exception e) {
                if (token != loadToken) return;
                catNames.clear();
                catList.clear();
                unresolvable.clear();
                if (value != null) {
                    for (Models.Category cat : value) {
                        if (cat == null || cat.id == null) continue;
                        catNames.put(cat.id, cat.name);
                        catList.add(cat);
                    }
                }
                updateGroupsButton();
                loadChannelsOnly(token);
            }
        });
    }

    /** Multi-select of the folders a test run should cover. */
    private void chooseGroups() {
        if (catList.isEmpty()) {
            Dialogs.info(c, Lang.t("Groups"), Lang.t("The groups have not been read yet."));
            return;
        }
        final java.util.List<Models.Category> sorted = new ArrayList<>(catList);
        java.util.Collections.sort(sorted, MatchResolver.SWEDISH_FIRST);
        String[] labels = new String[sorted.size()];
        final boolean[] checked = new boolean[sorted.size()];
        java.util.Set<String> selected = App.get().store.healthGroups();
        java.util.Set<String> pickedLive = App.get().store.pickedGroups("live");
        String filter = App.get().store.categoryFilter();
        boolean filtering = filter != null && !filter.trim().isEmpty();
        for (int i = 0; i < sorted.size(); i++) {
            Models.Category cat = sorted.get(i);
            labels[i] = cat.name == null || cat.name.isEmpty() ? cat.id : cat.name;
            checked[i] = selected.isEmpty()
                    ? ((pickedLive.isEmpty() || pickedLive.contains(cat.id))
                        && (!filtering || Util.matchesCategoryFilter(labels[i], filter)))
                    : selected.contains(cat.id);
        }
        final java.util.Set<String> working = new java.util.LinkedHashSet<>();
        for (int i = 0; i < sorted.size(); i++) if (checked[i]) working.add(sorted.get(i).id);
        Dialogs.checkList(c, Lang.t("Groups for the channel test"),
                Lang.t("Choose which groups to test. \"All groups\" follows ")
                        + Lang.t("your normal filters."),
                Lang.t("All groups"), labels, checked, new Dialogs.CheckList() {
                    @Override public void toggled(int index, boolean on) {
                        String id = sorted.get(index).id;
                        if (on) working.add(id); else working.remove(id);
                        App.get().store.setHealthGroups(working);
                        updateGroupsButton();
                    }
                    @Override public void cleared() {
                        working.clear();
                        App.get().store.setHealthGroups(working);
                        updateGroupsButton();
                    }
                    @Override public void closed() {
                        updateGroupsButton();
                        loadChannels();
                    }
                });
    }

    private void updateGroupsButton() {
        if (btnGroups == null) return;
        int n = App.get().store.healthGroups().size();
        int liveN = App.get().store.pickedGroups("live").size();
        if (n > 0) btnGroups.setText(Lang.t("Groups: ") + n + Lang.n(n, " selected"));
        else if (liveN > 0) btnGroups.setText(Lang.t("Groups: Live TV selection (") + liveN + ")");
        else btnGroups.setText(Lang.t("Groups: the filter"));
    }

    /** Rows read per query while collecting the ids to test. */
    private static final int BATCH = 300;
    private static final int MAX_TEST_IDS = 40000;

    private static final class Collected {
        final java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        boolean capped;
        int total;      // catalogue size when known (unrestricted selection), else 0
    }

    /**
     * Collects the stream ids the test will cover. Channels are read in batches of
     * {@link #BATCH} through livePageIn (never the whole catalogue at once) and only
     * their ids are kept; HealthTest reads the channel objects again in chunks while
     * it runs.
     */
    private void loadChannelsOnly(final int token) {
        final Source s = App.get().source;
        if (s == null) return;
        channelsLoading = true;
        headerStatus.setText(Lang.t("Loading channels…"));
        final TextView statusView = headerStatus;

        final String filter = App.get().store.categoryFilter();
        final java.util.Map<String, String> hiddenCats = new java.util.HashMap<>(
                App.get().store.hidden("cat"));
        final java.util.Map<String, String> hiddenLive = new java.util.HashMap<>(
                App.get().store.hidden("live"));
        boolean parental = false;
        try { parental = App.get().store.parentalEnabled(); } catch (Exception ignored) {}
        final boolean filtering = filter != null && !filter.trim().isEmpty();
        final boolean hideAdult = parental;
        final java.util.Map<String, String> names = new java.util.HashMap<>(catNames);

        // Same selection as Live-TV: chosen test groups, else picked groups + text filter.
        final java.util.Set<String> selectedGroups = App.get().store.healthGroups();
        final java.util.Set<String> picked = App.get().store.pickedGroups("live");
        final boolean restricted = !selectedGroups.isEmpty() || !picked.isEmpty() || filtering;
        // Ids that may be listed (null = no restriction) and ids that never may (hidden/adult).
        java.util.Set<String> want = null;
        final java.util.Set<String> never = new java.util.LinkedHashSet<>();
        for (java.util.Map.Entry<String, String> e : names.entrySet()) {
            String name = e.getValue() == null ? "" : e.getValue();
            if (hiddenCats.containsKey(e.getKey()) || hiddenCats.containsKey(name)
                    || (hideAdult && Util.isAdult(name))) never.add(e.getKey());
        }
        if (restricted) {
            want = new java.util.LinkedHashSet<>();
            for (java.util.Map.Entry<String, String> e : names.entrySet()) {
                String id = e.getKey();
                String name = e.getValue() == null ? "" : e.getValue();
                if (never.contains(id)) continue;
                if (!selectedGroups.isEmpty()) {
                    if (!selectedGroups.contains(id)) continue;
                } else {
                    if (!picked.isEmpty() && !picked.contains(id)) continue;
                    if (filtering && !Util.matchesCategoryFilter(name, filter)) continue;
                }
                want.add(id);
            }
        }
        final java.util.Set<String> wantSet = want;
        // SQLite caps bound parameters: past 400 ids the per-row check below does the work.
        final List<String> wantedList = wantSet != null && wantSet.size() <= 400
                ? new ArrayList<>(wantSet) : null;
        final List<String> excludedList = never.size() <= 400 ? new ArrayList<>(never) : null;
        final boolean emptySelection = wantSet != null && wantSet.isEmpty() && !names.isEmpty();

        final long t0 = System.currentTimeMillis();
        App.get().bg(new App.Job<Collected>() {
            @Override public Collected run() throws Exception {
                Collected out = new Collected();
                if (emptySelection) return out;
                int catalogueSize = 0;
                try { catalogueSize = s.liveCount(); } catch (Exception ignored) {}
                if (wantSet == null) out.total = catalogueSize;
                int offset = 0;
                int restarts = 0;
                boolean last = false;
                while (token == loadToken) {
                    // The catalogue was re-synced between two pages (offsets would skip
                    // or repeat rows): start the read over, at most a few times.
                    if (offset > 0 && restarts < 3) {
                        int now = catalogueSize;
                        try { now = s.liveCount(); } catch (Exception ignored) {}
                        if (now != catalogueSize) {
                            catalogueSize = now;
                            if (wantSet == null) out.total = now;
                            out.ids.clear();
                            offset = 0;
                            restarts++;
                        }
                    }
                    List<Models.Channel> page;
                    if (last) {
                        // Channels hidden as dead are tested too, or they could never come back.
                        page = s.liveByIds(new ArrayList<>(HealthTest.get(c).brokenIds()));
                    } else if (wantedList == null && (excludedList == null || excludedList.isEmpty())) {
                        page = s.livePage("", BATCH, offset);
                    } else {
                        page = s.livePageIn(wantedList, excludedList, BATCH, offset);
                    }
                    if (page == null) break;
                    offset += page.size();
                    for (Models.Channel ch : page) {
                        if (hiddenLive.containsKey(ch.id)) continue;
                        if (hiddenCats.containsKey(ch.group)) continue;
                        String cat = names.get(ch.group);
                        if (cat != null) {
                            if (hiddenCats.containsKey(cat)) continue;
                            if (hideAdult && Util.isAdult(cat)) continue;
                            if (wantSet != null && !wantSet.contains(ch.group)) continue;
                        } else if (wantSet != null) {
                            // Unknown category: only the text filter can still accept it.
                            if (!selectedGroups.isEmpty() || !picked.isEmpty()) continue;
                            if (filtering && !Util.matchesCategoryFilter(ch.group, filter)) continue;
                        }
                        out.ids.add(ch.id);
                        if (out.ids.size() >= MAX_TEST_IDS) { out.capped = true; break; }
                    }
                    if (out.capped) break;
                    final int seen = offset, kept = out.ids.size(), total = out.total;
                    App.get().ui(new Runnable() {
                        @Override public void run() {
                            if (token != loadToken) return;
                            long sec = (System.currentTimeMillis() - t0) / 1000;
                            statusView.setText(Lang.t("Reading channels… ") + seen
                                    + (total > 0 ? Lang.t(" of ") + total : "") + "  ·  " + kept
                                    + Lang.n(kept, " selected  ·  ") + String.format(java.util.Locale.US,
                                    "%02d:%02d", sec / 60, sec % 60));
                        }
                    });
                    if (last) break;
                    last = page.size() < BATCH;
                }
                return out;
            }
        }, new App.Done<Collected>() {
            @Override public void done(Collected value, Exception e) {
                if (token != loadToken) return;
                channelsLoading = false;
                if (e != null) {
                    App.logError("channel test", e);
                    headerStatus.setText(headText = Lang.t("Error: ") + Util.netError(e) + Lang.t("  Press here to try again."));
                    return;
                }
                testIds.clear();
                if (value != null) testIds.addAll(value.ids);

                lastHidden = App.get().store.hiddenVersion();
                lastFilter = filter;
                lastPicked = String.valueOf(App.get().store.pickedGroups("live"));
                headerStatus.setText(headText = testIds.size() + Lang.n(testIds.size(), " channels")
                        + (filtering ? Lang.t("  ·  filter: ") + filter : "")
                        + (value != null && value.capped ? Lang.t("  ·  choose groups for more") : ""));
                brokenVersion = -1;
                rebuildBroken();
                refresh();
                if (testIds.isEmpty()) {
                    empty.setText(filtering
                            ? Lang.t("Your filters hide every channel here.\nChange them in Settings → Filters and lock.")
                            : Lang.t("No channels found."));
                } else {
                    empty.setText(Lang.t("No broken channels\nRun a test to find channels that do not start."));
                }
            }
        });
    }

    private void startTest(final boolean onlyBroken) {
        if (testIds.isEmpty()) {
            Dialogs.info(c, Lang.t("Channel test"), Lang.t("No channels to test. The list may still be loading, or your filters hide everything."));
            return;
        }
        HealthTest t = HealthTest.get(c);
        if (t.isRunning()) {
            Dialogs.info(c, Lang.t("Channel test"), Lang.t("A test is already running. Cancel it first."));
            return;
        }
        if (onlyBroken) {
            HealthTest.Counts counts = t.counts();
            if (counts.bad + counts.unclear == 0) {
                Dialogs.info(c, Lang.t("Channel test"), Lang.t("There are no broken channels to test again."));
                return;
            }
        }
        MiniPlayer.askStop(c, new Runnable() {
            @Override public void run() {
                HealthTest.get(c).start(new ArrayList<>(testIds), onlyBroken);
                if (onlyBroken && !HealthTest.get(c).isRunning()) {
                    Dialogs.info(c, Lang.t("Channel test"), Lang.t("No broken channels in the selected groups."));
                }
                refresh();
            }
        });
    }

    private void refresh() {
        HealthTest t = HealthTest.get(c);
        int stream = MiniPlayer.isVisible() ? View.VISIBLE : View.GONE;
        if (btnStream.getVisibility() != stream) {
            if (btnStream.hasFocus()) btnStart.requestFocus();
            btnStream.setVisibility(stream);
        }
        root.setKeepScreenOn(t.isRunning());
        int shown = t.isRunning() ? View.VISIBLE : View.GONE;
        if (btnPause.getVisibility() != shown) {
            if (btnPause.hasFocus() || btnStop.hasFocus()) btnStart.requestFocus();
            btnPause.setVisibility(shown);
            btnStop.setVisibility(shown);
        }
        if (lastTestView != null) {
            // The completion time only changes when a run ends: re-read it when the
            // running state flips, not on every tick.
            boolean running = t.isRunning();
            if (running != lastRunning || lastRunText == null) {
                lastRunning = running;
                long at = 0;
                try { at = App.get().store.healthCompletedAt(); } catch (Exception ignored) {}
                lastRunText = Lang.t("Last full test: ") + when(at);
            }
            setIfChanged(lastTestView, lastRunning ? lastRunText + Lang.t("  ·  running now") : lastRunText);
        }
        HealthTest.Counts counts = counts();
        setIfChanged(chipOk, Lang.t("Working##count ") + counts.ok);
        setIfChanged(chipSlow, Lang.t("Slow##count ") + counts.slow);
        setIfChanged(chipBad, Lang.t("Broken##count ") + counts.bad);
        setIfChanged(chipUnclear, Lang.t("Uncertain##count ") + counts.unclear);

        int done = t.processed();
        int total = t.total();
        if (t.isRunning()) {
            long eta = t.etaMs();
            String etaText = eta > 0 ? Lang.t("  ·  done in about ") + dur(eta)
                    : (done > 0 ? Lang.t("  ·  estimating time…") : "");
            stateText.setText((t.isPaused() ? Lang.t("Paused") : Lang.t("Testing")) + "  "
                    + done + " / " + total
                    + (t.active() > 0 ? "  ·  " + t.active() + Lang.n(t.active(), " active") : "")
                    + (t.note().isEmpty() ? "" : "  ·  " + t.note())
                    + etaText);
            btnStart.setText(Lang.t("Running…"));
        } else if (total > 0 && done >= total) {
            stateText.setText(Lang.t("Done  ·  ") + total + Lang.n(total, " tested"));
            btnStart.setText(Lang.t("Start the test"));
        } else if (done > 0) {
            stateText.setText(Lang.t("Partly done  ·  ") + done + " / " + total);
            btnStart.setText(Lang.t("Continue"));
        } else {
            if (testIds.isEmpty()) {
                stateText.setText(channelsLoading ? Lang.t("Loading channels…") : Lang.t("Not started"));
            } else {
                long avg = t.avgProbeMs();
                String est = "";
                if (avg > 0) {
                    int conc = Math.max(1, App.get().store.healthConcurrency());
                    long ms = avg * testIds.size() / conc;
                    est = Lang.t("  ·  about ") + dur(ms) + Lang.t(" for all");
                }
                stateText.setText(Lang.t("Not started  ·  ") + testIds.size() + Lang.n(testIds.size(), " channels") + est);
            }
            btnStart.setText(Lang.t("Start the test"));
        }
        btnPause.setText(t.isPaused() ? Lang.t("Continue") : Lang.t("Pause"));
        int pct = total > 0 ? (int) (done * 1000L / total) : 0;
        progress.setProgress(Math.max(0, Math.min(1000, pct)));
        if (!channelsLoading) setIfChanged(headerStatus, t.isRunning() ? Lang.t("Test running") : headText);
        // A button only when it can retry; as plain text it caught the remote.
        String head = headerStatus.getText().toString();
        headerStatus.setFocusable(head.startsWith(Lang.t("Error")) || head.startsWith(Lang.t("No account")));

        // The three option buttons only change when a setting does.
        int sv = App.get().store.settingsVersion();
        if (sv != shownSettings) {
            shownSettings = sv;
            boolean ping = App.get().store.healthPing();
            btnPing.setText(Lang.t("Ping only: ") + (ping ? Lang.t("on") : Lang.t("off")));
            desc.setText((ping ? PING_INFO : Lang.t("The test tries to start every channel for a short moment."))
                    + Lang.t(" You can leave this page, the test continues in the background."));
            btnTimeout.setText(Lang.t("Wait at most ") + App.get().store.healthTimeout() + " s");
            btnConc.setText(Lang.t("Test at the same time: ") + App.get().store.healthConcurrency());
            int cap = App.get().store.healthMaxRun();
            btnCap.setText(cap <= 0 ? Lang.t("Number: all") : Lang.t("At most ") + cap + Lang.n(cap, " channels"));
        }
    }

    private int shownSettings = -1;
    private boolean lastRunning;
    private String lastRunText;

    private static void setIfChanged(TextView v, String text) {
        if (!text.contentEquals(v.getText())) v.setText(text);
    }

    private void rebuildBroken() {
        HealthTest t = HealthTest.get(c);
        long v = t.version();
        if (adapter != null && v == brokenVersion) return;
        brokenVersion = v;
        java.util.Set<String> bad = t.badIds();
        java.util.Map<String, String> hiddenLive = App.get().store.hidden("live");
        java.util.Map<String, String> hiddenCats = App.get().store.hidden("cat");
        boolean parental = false;
        try { parental = App.get().store.parentalEnabled(); } catch (Exception ignored) {}
        final List<Models.Channel> before = new ArrayList<>(broken);
        broken.clear();
        java.util.List<String> missing = new ArrayList<>();
        for (String id : bad) {
            Models.Channel ch = brokenById.get(id);
            if (ch != null) {
                if (hiddenLive.containsKey(id) || hiddenCats.containsKey(ch.group)) continue;
                String cat = catNames.get(ch.group);
                if (cat != null) {
                    if (hiddenCats.containsKey(cat)) continue;
                    if (parental && Util.isAdult(cat)) continue;
                }
                broken.add(ch);
            } else if (!unresolvable.contains(id)) {
                missing.add(id);
            }
        }
        // Drop objects whose channel is no longer broken (retested OK / reset).
        brokenById.keySet().retainAll(bad);
        if (adapter == null) {
            adapter = new BrokenAdapter();
            list.setAdapter(adapter);
            list.addItemDecoration(new Space(0, 3));
        } else notifyBrokenChanged(before);
        empty.setVisibility(broken.isEmpty() ? View.VISIBLE : View.GONE);
        // Saved results survive restarts: only the broken channels are fetched, by id,
        // in chunks - never the whole catalogue.
        if (!missing.isEmpty() && !resolvingBroken) resolveBroken(missing);
        if (!broken.isEmpty() && nothingFocused()) {
            list.post(new Runnable() {
                @Override public void run() {
                    View v = list.getLayoutManager().findViewByPosition(0);
                    if (v != null && nothingFocused()) v.requestFocus();
                }
            });
        }
    }

    /** In the whole window: with the remote in the menu, a new result must not pull it back here. */
    private boolean nothingFocused() { return root.getRootView().findFocus() == null; }

    /**
     * Same channels in the same order (the usual tick while a test runs): only the
     * rows on screen are rebound. Anything else changes the list structure.
     */
    private void notifyBrokenChanged(List<Models.Channel> before) {
        boolean same = before.size() == broken.size();
        for (int i = 0; same && i < before.size(); i++) {
            if (before.get(i) != broken.get(i)) same = false;
        }
        if (!same) {
            // Keep focus on the same channel, or the nearest row if it left the list.
            View row = list.getFocusedChild();
            int at = row == null ? -1 : list.getChildAdapterPosition(row);
            adapter.notifyDataSetChanged();
            if (at < 0) return;
            if (broken.isEmpty()) { Ui.focusFirst(root); return; }
            int now = at < before.size() ? broken.indexOf(before.get(at)) : -1;
            final int target = now >= 0 ? now : Math.min(at, broken.size() - 1);
            list.scrollToPosition(target);
            list.postDelayed(new Runnable() {
                @Override public void run() {
                    View w = list.getLayoutManager().findViewByPosition(target);
                    View f = root.getRootView().findFocus();
                    if (f != null && f.isSelected()) return;   // gone to the menu meanwhile
                    if (w != null) w.requestFocus();
                }
            }, 80);
            return;
        }
        RecyclerView.LayoutManager lm = list.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager) || broken.isEmpty()) return;
        int first = ((LinearLayoutManager) lm).findFirstVisibleItemPosition();
        int last = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        if (first < 0 || last < first) return;
        adapter.notifyItemRangeChanged(first, last - first + 1);
    }

    private void resolveBroken(final List<String> ids) {
        final Source s = App.get().source;
        if (s == null) return;
        final List<String> wanted = ids.size() > 600 ? new ArrayList<>(ids.subList(0, 600)) : ids;
        resolvingBroken = true;
        App.get().bg(new App.Job<List<Models.Channel>>() {
            @Override public List<Models.Channel> run() throws Exception {
                return s.liveByIds(wanted);
            }
        }, new App.Done<List<Models.Channel>>() {
            @Override public void done(List<Models.Channel> value, Exception e) {
                resolvingBroken = false;
                if (e != null || value == null) return;
                java.util.Set<String> got = new java.util.HashSet<>();
                for (Models.Channel ch : value) { brokenById.put(ch.id, ch); got.add(ch.id); }
                for (String id : wanted) if (!got.contains(id)) unresolvable.add(id);
                brokenVersion = -1;
                rebuildBroken();
            }
        });
    }

    private static String dur(long ms) {
        long sec = Math.max(0, ms / 1000);
        if (sec < 60) return sec + " s";
        long min = sec / 60;
        if (min < 60) return min + " min";
        return (min / 60) + " h " + (min % 60) + " min";
    }

    private static String when(long at) {
        if (at <= 0) return Lang.t("never");
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",
                java.util.Locale.US);
        String d = f.format(new java.util.Date(at));
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(new java.util.Date());
        if (d.startsWith(today)) return Lang.t("today ") + d.substring(11);
        long day = 24 * 3600 * 1000L;
        String yesterday = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(new java.util.Date(System.currentTimeMillis() - day));
        if (d.startsWith(yesterday)) return Lang.t("yesterday ") + d.substring(11);
        return d;
    }

    private void cycleTimeout() {
        int[] steps = {5, 8, 12, 20};
        int cur = App.get().store.healthTimeout();
        int next = steps[0];
        for (int i = 0; i < steps.length; i++) if (steps[i] == cur) next = steps[(i + 1) % steps.length];
        App.get().store.setHealthTimeout(next);
        refresh();
    }

    private void cycleConcurrency() {
        int[] steps = {4, 8, 12, 16};
        int cur = App.get().store.healthConcurrency();
        int next = steps[0];
        for (int i = 0; i < steps.length; i++) if (steps[i] == cur) next = steps[(i + 1) % steps.length];
        App.get().store.setHealthConcurrency(next);
        refresh();
    }

    private static final String PING_INFO = Lang.t("Fetches the start of every channel and times it. Finds channels that are dead, empty or slow. ")
            + Lang.t("Faster than the full test, but does not check that the picture works.");

    private void cycleCap() {
        int[] steps = {500, 1000, 2000, 0};
        int cur = App.get().store.healthMaxRun();
        int next = steps[0];
        for (int i = 0; i < steps.length; i++) if (steps[i] == cur) next = steps[(i + 1) % steps.length];
        App.get().store.setHealthMaxRun(next);
        refresh();
    }

    private TextView chip(String label, int color) {
        TextView t = Ui.text(c, label, 12, color, true);
        t.setBackground(Ui.shape(0x14FFFFFF, 7, c, 0x22FFFFFF, 1));
        t.setPadding(Ui.dp(c, 10), Ui.dp(c, 4), Ui.dp(c, 10), Ui.dp(c, 4));
        return t;
    }

    private TextView action(String label, boolean primary) {
        TextView t = Dialogs.button(c, label, primary);
        t.setTextSize(13);
        return t;
    }

    private View actionRow(TextView... buttons) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setFocusable(false);   // no ring of its own: the remote would vanish here
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(c, 8);
        row.setPadding(0, Ui.dp(c, 8), 0, 0);
        for (TextView b : buttons) {
            row.addView(b);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
            lp.leftMargin = Ui.dp(c, 4);
            b.setLayoutParams(lp);
        }
        hs.addView(row);
        return hs;
    }

    private TextView optionButton() {
        TextView t = Dialogs.button(c, "", false);
        t.setTextSize(12);
        return t;
    }

    private class BrokenAdapter extends RecyclerView.Adapter<BrokenAdapter.H> {
        class H extends RecyclerView.ViewHolder {
            final LinearLayout box;
            final LogoView logo;
            final TextView name, sub, badge;
            H(LinearLayout v) {
                super(v);
                box = v;
                logo = (LogoView) v.getChildAt(0);
                LinearLayout col = (LinearLayout) v.getChildAt(1);
                name = (TextView) col.getChildAt(0);
                sub = (TextView) col.getChildAt(1);
                badge = (TextView) v.getChildAt(2);
            }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout row = Ui.row(c, 12);
            Ui.pad(row, 12, 7, 12, 7);
            row.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 9, Ui.LINE, 1));
            LogoView logo = new LogoView(c, 58, 38, 7);
            row.addView(logo, new LinearLayout.LayoutParams(Ui.dp(c, 58), Ui.dp(c, 38)));
            LinearLayout col = Ui.col(c);
            TextView name = Ui.text(c, "", 14, Ui.TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = Ui.text(c, "", 11, Ui.DIM, false);
            sub.setSingleLine(true);
            col.addView(name);
            col.addView(sub);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView badge = Ui.text(c, Lang.t("BROKEN"), 10, Ui.DANGER, true);
            badge.setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 8), Ui.dp(c, 3));
            badge.setBackground(Ui.shape(0x22FF8A94, 6, c, 0x55FF8A94, 1));
            row.addView(badge);
            Ui.focusable(row);
            return new H(row);
        }

        @Override public void onBindViewHolder(final H holder, int position) {
            final Models.Channel ch = broken.get(position);
            HealthTest.Result r = HealthTest.get(c).get(ch.id);
            holder.name.setText(ch.name);
            holder.logo.setImage(ch.logo, ch.name);
            String label = r == null ? "" : r.label();
            if (r != null && r.ms > 0) label += "  ·  " + r.ms + " ms";
            holder.sub.setText(label);
            boolean unclear = r != null && "unclear".equals(r.state);
            holder.badge.setText(unclear ? Lang.t("UNCLEAR") : Lang.t("BROKEN"));
            holder.badge.setTextColor(unclear ? Ui.DIM : Ui.DANGER);
            holder.badge.setBackground(Ui.shape(unclear ? 0x22FFFFFF : 0x22FF8A94,
                    6, c, unclear ? 0x44FFFFFF : 0x55FF8A94, 1));
            Ui.press(holder.box, new Runnable() {
                @Override public void run() { Openers.playChannel(c, ch, "health"); }
            }, new Runnable() {
                @Override public void run() {
                    ChannelMenu.show(c, ch, new Runnable() {
                        @Override public void run() {
                            rebuildBroken();
                        }
                    }, null);
                }
            });
        }

        @Override public int getItemCount() { return broken.size(); }
    }
}
