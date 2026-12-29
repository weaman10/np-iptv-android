package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.App;
import com.npiptv.app.data.FootballFeed;
import com.npiptv.app.data.MatchResolver;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Channel picker for a match: country filter -> group/library -> channel, plus search.
 *
 * Everything is loaded lazily: only the category list is fetched up front, one category
 * at a time is opened, and search uses the indexed source query. Loading the entire
 * catalogue (which can be 100k channels on a TV) is never required.
 */
public final class ChannelPicker {
    private ChannelPicker() {}

    /** Country codes/words that playlists put in front of groups and channel names. */
    private static final String[][] COUNTRIES = {
            {"SE", "SE", "SVERIGE", "SWEDEN", "SWE", "SVENSKA"},
            {"UK", "UK", "GB", "ENGLAND", "BRITAIN", "BRITISH"},
            {"SC", "SC", "SCANDINAVIA", "SCANDINAVIEN", "SCANDINAVIAN", "NORDIC", "NORDEN"},
            {"NO", "NO", "NORGE", "NORWAY", "NORWEGIAN"},
            {"DK", "DK", "DANMARK", "DENMARK", "DANISH"},
            {"FI", "FI", "FINLAND", "SUOMI", "FINNISH"},
            {"US", "US", "USA", "AMERICA", "AMERICAN"},
            {"CA", "CA", "CANADA", "CANADIAN"},
            {"DE", "DE", "GERMANY", "DEUTSCHLAND", "GERMAN"},
            {"FR", "FR", "FRANCE", "FRENCH"},
            {"ES", "ES", "SPAIN", "ESPANA", "SPANISH"},
            {"IT", "IT", "ITALY", "ITALIA", "ITALIAN"},
            {"NL", "NL", "NETHERLANDS", "HOLLAND", "DUTCH"},
            {"PL", "PL", "POLAND", "POLSKA", "POLISH"},
            {"PT", "PT", "PORTUGAL", "PORTUGUESE"},
            {"TR", "TR", "TURKEY", "TURKIYE", "TURKISH"},
            {"AR", "AR", "ARABIC", "ARABIA", "ARAB"},
            {"IN", "IN", "INDIA", "INDIAN"},
            {"PK", "PK", "PAKISTAN", "PAKISTANI"},
            {"BR", "BR", "BRAZIL", "BRASIL", "BRAZILIAN"},
            {"EXYU", "EXYU", "BALKAN", "BALKANS"}
    };

    /** One row in the list: either a group header or a channel. */
    private static final class Row {
        final String title;
        final String sub;
        final String groupId;    // group row
        final Models.Channel ch; // channel row
        final boolean back;

        Row(String title, String sub, String groupId, Models.Channel ch, boolean back) {
            this.title = title;
            this.sub = sub;
            this.groupId = groupId;
            this.ch = ch;
            this.back = back;
        }
    }

    public static void pick(final Context c, final FootballFeed.Match match,
                            final Runnable after) {
        if (match == null) return;
        final Source s = App.get().source;
        new Picker(c, match, s, after).show();
    }

    public interface Picked { void picked(Models.Channel ch); }

    /** The same picker for any purpose. */
    static void pick(Context c, String title, Picked picked) {
        FootballFeed.Match none = new FootballFeed.Match();
        none.title = title;
        Picker p = new Picker(c, none, App.get().source, null);
        p.picked = picked;
        p.show();
    }

    private static String countryOf(String text) {
        String raw = text == null ? "" : text.toUpperCase();
        String[] tokens = raw.split("[^A-Z0-9]+");
        List<String> head = new ArrayList<>();
        List<String> tail = new ArrayList<>();
        for (String t : tokens) {
            if (t.isEmpty() || t.length() > 14) continue;
            head.add(t);
            if (head.size() >= 3) break;
        }
        for (int i = tokens.length - 1; i >= 0 && tail.size() < 2; i--) {
            String t = tokens[i];
            if (t.isEmpty() || t.length() > 14) continue;
            tail.add(t);
        }
        String hit = matchCountry(head);
        return hit.isEmpty() ? matchCountry(tail) : hit;
    }

    private static String matchCountry(List<String> tokens) {
        for (String t : tokens) {
            for (String[] row : COUNTRIES) {
                for (int i = 1; i < row.length; i++) {
                    if (row[i].equals(t)) return row[0];
                }
            }
        }
        return "";
    }

    /** The actual dialog with group navigation, search and country chips. */
    private static final class Picker {
        private final Context c;
        private final FootballFeed.Match match;
        private final Source source;
        private final Runnable after;
        private Picked picked;
        private final Dialog d;
        private final RecyclerView list;
        private final TextView crumb, status;
        private final EditText input;
        private TextView closeBtn;
        private final LinearLayout chipRow;
        private final Adapter adapter = new Adapter();
        private final android.os.Handler handler = new android.os.Handler();

        private final List<Models.Category> cats = new ArrayList<>();
        private final Map<String, String> catNames = new LinkedHashMap<>();
        private final Map<String, String> catCountry = new LinkedHashMap<>();
        /** Last few opened groups only (access order, oldest dropped past 8). */
        private final Map<String, List<Models.Channel>> groupCache =
                new LinkedHashMap<String, List<Models.Channel>>(16, 0.75f, true) {
                    @Override protected boolean removeEldestEntry(
                            Map.Entry<String, List<Models.Channel>> eldest) {
                        return size() > 8;
                    }
                };
        private final List<String> countries = new ArrayList<>();

        private String country = "";
        /** Picked live category ids (in memory for this open picker); empty = all groups. */
        private final Set<String> pickedGroups = new LinkedHashSet<>();
        private String groupId = null;
        /** Group last opened, so BACK to the group level lands on it again. */
        private String lastGroupId = null;
        private String query = "";
        private volatile int loadToken = 0;

        private final Runnable filterTask = new Runnable() {
            @Override public void run() { onQuery(); }
        };
        private long tickStart;
        private String tickBase = "";
        private final Runnable ticker = new Runnable() {
            @Override public void run() {
                long sec = (System.currentTimeMillis() - tickStart) / 1000;
                String mmss = String.format(java.util.Locale.US, "%02d:%02d", sec / 60, sec % 60);
                int n = 0;
                try { n = com.npiptv.app.data.XtreamSource.syncCount; } catch (Throwable ignored) {}
                setStatus(tickBase + "  " + mmss + (n > 0 ? "  ·  " + n + Lang.n(n, " channels loaded") : ""));
                handler.postDelayed(this, 900);
            }
        };

        Picker(Context c, FootballFeed.Match match, Source source, Runnable after) {
            this.c = c;
            this.match = match;
            this.source = source;
            this.after = after;
            d = new Dialog(c, android.R.style.Theme_Material_Dialog_NoActionBar);
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);
            Window win = d.getWindow();
            if (win != null) {
                win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                win.setDimAmount(0.7f);
            }

            LinearLayout panel = Ui.col(c);
            panel.setBackground(Ui.panelBg(c));
            Ui.pad(panel, 18, 14, 18, 12);

            LinearLayout head = Ui.row(c, 10);
            LinearLayout titles = Ui.col(c);
            titles.addView(Ui.text(c, Lang.t("Choose channel"), 19, Ui.TEXT, true));
            TextView sub = Ui.text(c, match.title, 11, Ui.DIM, false);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titles.addView(sub);
            head.addView(titles, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView close = Dialogs.button(c, Lang.t("Close"), false);
            closeBtn = close;
            close.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { d.dismiss(); }
            });
            head.addView(close);
            panel.addView(head);

            HorizontalScrollView hs = new HorizontalScrollView(c);
            hs.setFocusable(false);   // no ring of its own: the remote would vanish here
            hs.setHorizontalScrollBarEnabled(false);
            chipRow = Ui.row(c, 8);
            Ui.pad(chipRow, 0, 8, 0, 8);
            hs.addView(chipRow);
            panel.addView(hs);

            input = new EditText(c);
            input.setImeOptions(Ui.IME_SEARCH);
            input.setHint(Lang.t("Search channel…"));
            input.setHintTextColor(Ui.DIM);
            input.setTextColor(Ui.TEXT);
            input.setTextSize(14);
            input.setSingleLine(true);
            input.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 9, Ui.LINE, 1));
            input.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 44));
            ilp.bottomMargin = Ui.dp(c, 4);
            panel.addView(input, ilp);
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int n) {
                    handler.removeCallbacks(filterTask);
                    handler.postDelayed(filterTask, 260);
                }
                @Override public void afterTextChanged(Editable s) {}
            });

            crumb = Ui.text(c, "", 11, Ui.DIM, true);
            Ui.pad(crumb, 2, 0, 2, 2);
            panel.addView(crumb);
            status = Ui.text(c, "", 11, Ui.DIM, false);
            Ui.pad(status, 2, 0, 2, 4);
            panel.addView(status);

            list = new RecyclerView(c);
            list.setLayoutManager(Ui.list(c));
            Busy.placeholders(list, status);
            list.setClipToPadding(false);
            list.setPadding(0, 0, 0, Ui.dp(c, 4));
            list.setAdapter(adapter);
            panel.addView(list, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

            d.setContentView(panel);
            d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                @Override public void onDismiss(android.content.DialogInterface dialog) {
                    ++loadToken;
                    handler.removeCallbacksAndMessages(null);
                }
            });
            d.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
                @Override public boolean onKey(android.content.DialogInterface dlg,
                                               int code, KeyEvent ev) {
                    if (code == KeyEvent.KEYCODE_BACK && ev.getAction() == KeyEvent.ACTION_UP) {
                        if (input.getText().toString().trim().length() > 0) {
                            // First BACK clears the search, the next one leaves the level.
                            input.setText("");
                            handler.removeCallbacks(filterTask);
                            onQuery();
                            return true;
                        }
                        if (groupId != null) {
                            backToGroups();
                            return true;
                        }
                    }
                    return false;
                }
            });
        }

        void show() {
            buildChips();
            setStatus(Lang.t("Loading groups…"));
            startTicker(Lang.t("Loading groups…"));
            adapter.set(new ArrayList<Row>());
            d.show();
            Window w = d.getWindow();
            if (w != null) {
                DisplayMetrics dm = c.getResources().getDisplayMetrics();
                int width = Math.min(dm.widthPixels - Ui.dp(c, 20), Ui.dp(c, 780));
                int height = Math.min(dm.heightPixels - Ui.dp(c, 28), Ui.dp(c, 700));
                w.setLayout(width, height);
            }
            loadCategories();
        }

        private void startTicker(String base) {
            handler.removeCallbacks(ticker);
            tickBase = base == null ? "" : base;
            tickStart = System.currentTimeMillis();
            handler.post(ticker);
        }

        private void stopTicker() {
            handler.removeCallbacks(ticker);
        }

        private void setStatus(String text) {
            status.setText(text == null ? "" : text);
        }

        private void loadCategories() {
            if (source == null) { stopTicker(); setStatus(Lang.t("No account is selected.")); return; }
            final int token = ++loadToken;
            App.get().bg(new App.Job<List<Models.Category>>() {
                @Override public List<Models.Category> run() throws Exception {
                    return source.liveCategories();
                }
            }, new App.Done<List<Models.Category>>() {
                @Override public void done(List<Models.Category> value, Exception e) {
                    if (token != loadToken) return;
                    stopTicker();
                    if (e != null) {
                        App.logError("channel picker", e);
                        setStatus(Util.netError(e));
                        return;
                    }
                    cats.clear();
                    catNames.clear();
                    catCountry.clear();
                    Set<String> found = new LinkedHashSet<>();
                    if (value != null) {
                        for (Models.Category cat : value) {
                            if (cat == null || cat.id == null) continue;
                            cats.add(cat);
                            String name = cat.name == null ? "" : cat.name;
                            catNames.put(cat.id, name);
                            String cc = countryOf(name);
                            catCountry.put(cat.id, cc);
                            if (!cc.isEmpty()) found.add(cc);
                        }
                    }
                    countries.clear();
                    countries.addAll(found);
                    Collections.sort(countries);
                    buildChips();
                    setStatus(cats.isEmpty() ? Lang.t("No groups found.") : "");
                    showGroups();
                }
            });
        }

        private void buildChips() {
            // Remember the focused chip so a rebuild does not drop focus onto "Stäng".
            int focused = -1;
            for (int i = 0; i < chipRow.getChildCount(); i++) {
                if (chipRow.getChildAt(i).hasFocus()) { focused = i; break; }
            }
            chipRow.removeAllViews();
            chipRow.addView(groupsChip());
            chipRow.addView(chip(Lang.t("ALL"), ""));
            for (String code : countries) chipRow.addView(chip(code, code));
            if (focused >= 0 && chipRow.getChildCount() > 0) {
                chipRow.getChildAt(Math.min(focused, chipRow.getChildCount() - 1)).requestFocus();
            }
        }

        /** True when focus sits in the search field or the chip row (keep it there). */
        private boolean focusOutsideList() {
            View cur = d.getCurrentFocus();
            if (cur == null) return false;
            if (cur == input) return true;
            for (View p = cur; p != null; ) {
                if (p == chipRow) return true;
                android.view.ViewParent vp = p.getParent();
                p = vp instanceof View ? (View) vp : null;
            }
            return false;
        }

        private boolean inPicked(String catId) {
            return pickedGroups.isEmpty() || (catId != null && pickedGroups.contains(catId));
        }

        private TextView groupsChip() {
            boolean on = !pickedGroups.isEmpty();
            String label = on ? Lang.t("GROUPS ") + pickedGroups.size() : Lang.t("GROUPS · ") + Lang.t("ALL");
            TextView t = Ui.text(c, label, 12, on ? Ui.TEXT : Ui.DIM, true);
            t.setPadding(Ui.dp(c, 14), Ui.dp(c, 7), Ui.dp(c, 14), Ui.dp(c, 7));
            t.setBackground(on
                    ? Ui.shape(Ui.alpha(Ui.accent(c), 0x33), 9, c, Ui.accent(c), 1)
                    : Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1));
            Ui.focusable(t);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { chooseGroups(); }
            });
            return t;
        }

        /** Same check list as the Sport guide group filter, but kept in memory only. */
        private void chooseGroups() {
            if (cats.isEmpty()) {
                setStatus(Lang.t("The groups are not loaded yet."));
                return;
            }
            final List<Models.Category> sorted = new ArrayList<>(cats);
            Collections.sort(sorted, MatchResolver.SWEDISH_FIRST);
            String[] labels = new String[sorted.size()];
            boolean[] checked = new boolean[sorted.size()];
            for (int i = 0; i < sorted.size(); i++) {
                String name = catNames.get(sorted.get(i).id);
                labels[i] = name == null || name.isEmpty() ? sorted.get(i).id : name;
                checked[i] = pickedGroups.contains(sorted.get(i).id);
            }
            final Set<String> before = new LinkedHashSet<>(pickedGroups);
            Dialogs.checkList(c, Lang.t("Filter by groups"),
                    Lang.t("Only show channels from the selected Live TV groups. ")
                            + Lang.t("\"All groups\" is on as long as nothing is selected."),
                    Lang.t("All groups"), labels, checked, new Dialogs.CheckList() {
                        @Override public void toggled(int index, boolean on) {
                            if (index < 0 || index >= sorted.size()) return;
                            if (on) pickedGroups.add(sorted.get(index).id);
                            else pickedGroups.remove(sorted.get(index).id);
                        }
                        @Override public void cleared() { pickedGroups.clear(); }
                        @Override public void closed() {
                            buildChips();
                            if (before.equals(pickedGroups)) return;
                            applyGroupFilter();
                        }
                    });
        }

        /** Reload the current view after the group filter changed; stale loads are dropped. */
        private void applyGroupFilter() {
            ++loadToken;
            stopTicker();
            handler.removeCallbacks(filterTask);
            query = input.getText().toString().trim();
            if (!query.isEmpty()) {
                groupId = null;
                search(query);
            } else if (groupId != null && inPicked(groupId)) {
                openGroup(groupId);
            } else {
                showGroups();
            }
        }

        private TextView chip(String label, final String id) {
            TextView t = Ui.text(c, label, 12, id.equals(country) ? Ui.TEXT : Ui.DIM, true);
            t.setPadding(Ui.dp(c, 14), Ui.dp(c, 7), Ui.dp(c, 14), Ui.dp(c, 7));
            t.setBackground(id.equals(country)
                    ? Ui.shape(Ui.alpha(Ui.accent(c), 0x33), 9, c, Ui.accent(c), 1)
                    : Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1));
            Ui.focusable(t);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    country = id;
                    groupId = null;
                    clearInput();
                    buildChips();
                    showGroups();
                }
            });
            return t;
        }

        /** The home team, or the away team when the match has no home team. */
        private String team() {
            String home = match.home == null ? "" : match.home.trim();
            return !home.isEmpty() ? home : match.away == null ? "" : match.away.trim();
        }

        private void showGroups() {
            ++loadToken;   // whatever still loads is not wanted any more
            stopTicker();
            groupId = null;
            int focusPos = 0;
            query = "";
            crumb.setText(Lang.t("GROUPS  ·  ") + cats.size());
            List<Row> rows = new ArrayList<>();
            List<Models.Category> sorted = new ArrayList<>(cats);
            Collections.sort(sorted, MatchResolver.SWEDISH_FIRST);
            for (Models.Category cat : sorted) {
                String cc = catCountry.get(cat.id);
                if (!country.isEmpty() && (cc == null || !cc.equals(country))) continue;
                if (!inPicked(cat.id)) continue;
                String name = catNames.get(cat.id);
                if (name == null || name.isEmpty()) name = cat.id;
                rows.add(new Row(name, "", cat.id, null, false));
            }
            String team = team();
            if (!team.isEmpty() && !rows.isEmpty()) {
                rows.add(0, new Row(Lang.t("SEARCH FOR THE TEAM  ·  ") + team, Lang.t("Find the channel by the team name"), null, null, false));
            }
            for (int i = 0; lastGroupId != null && i < rows.size(); i++) {
                if (lastGroupId.equals(rows.get(i).groupId)) { focusPos = i; break; }
            }
            adapter.set(rows, focusPos);
            if (rows.isEmpty()) {
                setStatus(!pickedGroups.isEmpty() ? Lang.t("No selected groups match the filter.")
                        : country.isEmpty() ? Lang.t("No groups found.")
                        : Lang.t("No groups for ") + country + ".");
            } else {
                setStatus(rows.size() + Lang.n(rows.size(), " groups"));
            }
        }

        /** Without the search that an edited field would start. */
        private void clearInput() {
            input.setText("");
            handler.removeCallbacks(filterTask);
        }

        private void backToGroups() {
            clearInput();
            showGroups();
        }

        private void onQuery() {
            query = input.getText().toString().trim();
            if (query.isEmpty()) {
                if (groupId != null) openGroup(groupId);
                else showGroups();
                return;
            }
            search(query);
        }

        private void openGroup(final String id) {
            groupId = id;
            lastGroupId = id;
            String name = catNames.get(id);
            crumb.setText(Lang.t("GROUP  ·  ") + (name == null || name.isEmpty() ? id : name));
            List<Models.Channel> cached = groupCache.get(id);
            if (cached != null) {
                ++loadToken;
                stopTicker();
                showChannels(cached);
                return;
            }
            adapter.set(new ArrayList<Row>());
            startTicker(Lang.t("Loading channels…"));
            final int token = ++loadToken;
            final String catName = catNames.get(id);
            App.get().bg(new App.Job<List<Models.Channel>>() {
                @Override public List<Models.Channel> run() throws Exception {
                    List<Models.Channel> got = source.liveForCategory(id);
                    List<Models.Channel> channels = got == null
                            ? new ArrayList<Models.Channel>() : new ArrayList<>(got);
                    if (channels.isEmpty()) {
                        // Some providers store the category name instead of its id on the
                        // channel; fall back to the list once so the folder is not empty
                        // when it should not be. Keyset pages, never all at once; an error
                        // here only means an empty folder.
                        try {
                            long lastRow = 0;
                            while (token == loadToken) {
                                List<Models.Channel> page = source.livePageAfter(null, null, lastRow, 500);
                                if (page == null || page.isEmpty()) break;
                                lastRow = page.get(page.size() - 1).row;
                                for (Models.Channel ch : page) {
                                    if (ch == null) continue;
                                    if (id.equals(ch.group)
                                            || (catName != null && catName.equals(ch.group))) {
                                        channels.add(ch);
                                    }
                                }
                                if (page.size() < 500) break;
                            }
                        } catch (Exception ignored) {}
                    }
                    return channels;
                }
            }, new App.Done<List<Models.Channel>>() {
                @Override public void done(List<Models.Channel> value, Exception e) {
                    if (token != loadToken || !id.equals(groupId)) return;
                    stopTicker();
                    if (e != null) {
                        App.logError("channel picker", e);
                        setStatus(Util.netError(e));
                        return;
                    }
                    List<Models.Channel> channels = value == null
                            ? new ArrayList<Models.Channel>() : value;
                    groupCache.put(id, channels);
                    showChannels(channels);
                }
            });
        }

        private void showChannels(List<Models.Channel> channels) {
            List<Models.Channel> sorted = new ArrayList<>(channels);
            Collections.sort(sorted, new Comparator<Models.Channel>() {
                @Override public int compare(Models.Channel a, Models.Channel b) {
                    return a.name.compareToIgnoreCase(b.name);
                }
            });
            List<Row> rows = new ArrayList<>();
            rows.add(new Row(Lang.t("‹ All groups"), "", null, null, true));
            for (Models.Channel ch : sorted) {
                if (ch == null || ch.name == null || ch.name.isEmpty()) continue;
                if (!query.isEmpty() && !Util.hasWords(Util.norm(ch.name), Util.norm(query))) continue;
                rows.add(new Row(ch.name, channelSub(ch), null, ch, false));
            }
            adapter.set(rows);
            setStatus(rows.size() > 1 ? (rows.size() - 1) + Lang.n((rows.size() - 1), " channels") : Lang.t("No channels here."));
        }

        private void search(final String text) {
            final int token = ++loadToken;
            crumb.setText(Lang.t("SEARCH RESULTS"));
            startTicker(Lang.t("Searching…"));
            final String q = text;
            final boolean filtered = !pickedGroups.isEmpty();
            final List<String> groups = new ArrayList<>(pickedGroups);
            App.get().bg(new App.Job<List<Models.Channel>>() {
                @Override public List<Models.Channel> run() throws Exception {
                    // The country filter below drops hits, so ask for plenty.
                    return source.searchLive(q, 1000, filtered ? groups : null, null);
                }
            }, new App.Done<List<Models.Channel>>() {
                @Override public void done(List<Models.Channel> value, Exception e) {
                    if (token != loadToken || !q.equals(query)) return;
                    stopTicker();
                    if (e != null) {
                        App.logError("channel picker", e);
                        setStatus(Util.netError(e));
                        return;
                    }
                    List<Row> rows = new ArrayList<>();
                    if (value != null) {
                        for (Models.Channel ch : value) {
                            if (ch == null || ch.name == null || ch.name.isEmpty()) continue;
                            String cc = countryOf(ch.name);
                            if (cc.isEmpty()) cc = catCountry.get(ch.group);
                            if (!country.isEmpty() && (cc == null || !cc.equals(country))) continue;
                            if (!inPicked(ch.group)) continue;
                            rows.add(new Row(ch.name, channelSub(ch), null, ch, false));
                        }
                    }
                    adapter.set(rows);
                    setStatus(rows.isEmpty()
                            ? (pickedGroups.isEmpty() ? Lang.t("No results.") : Lang.t("No results in the selected groups."))
                            : rows.size() + Lang.n(rows.size(), " results"));
                }
            });
        }

        private String channelSub(Models.Channel ch) {
            String cat = catNames.get(ch.group);
            if (cat == null || cat.isEmpty()) cat = "";
            if (ch.num != null && !ch.num.isEmpty()) {
                return cat.isEmpty() ? ch.num : cat + "  ·  " + ch.num;
            }
            return cat;
        }

        private void choose(Row row) {
            if (row.back) {
                backToGroups();
                return;
            }
            if (row.ch == null) {
                if (row.groupId == null && row.title.startsWith(Lang.t("SEARCH FOR THE TEAM"))) {
                    input.setText(team());
                    return;
                }
                if (row.groupId != null) {
                    // A search must not keep filtering the folder view.
                    clearInput();
                    query = "";
                    openGroup(row.groupId);
                }
                return;
            }
            final Models.Channel ch = row.ch;
            if (picked != null) { d.dismiss(); picked.picked(ch); return; }
            App.get().store.setManualChannelFor(match, ch.id, ch.name, ch.url);
            d.dismiss();
            if (after != null) after.run();
            Dialogs.info(c, Lang.t("Channel selected"),
                    ch.name + Lang.t(" is now linked to:\n") + match.title
                            + "\n" + match.timeLabel + "  ·  " + match.league);
        }

        private class Adapter extends RecyclerView.Adapter<Adapter.H> {
            private final List<Row> rows = new ArrayList<>();

            void set(List<Row> items) { set(items, 0); }

            /** Replace rows; moves focus to {@code focusPos} only if focus is not in the
             *  search field or chip row, so typing keeps the keyboard open. */
            void set(List<Row> items, final int focusPos) {
                rows.clear();
                rows.addAll(items);
                notifyDataSetChanged();
                if (rows.isEmpty() || focusOutsideList()) return;
                final int pos = Math.max(0, Math.min(focusPos, rows.size() - 1));
                list.scrollToPosition(pos);
                list.post(new Runnable() {
                    int tries = 0;
                    @Override public void run() {
                        if (focusOutsideList()) return;
                        RecyclerView.LayoutManager lm = list.getLayoutManager();
                        View v = lm == null ? null : lm.findViewByPosition(pos);
                        if (v != null) v.requestFocus();
                        else if (++tries < 3) list.post(this);
                    }
                });
            }

            class H extends RecyclerView.ViewHolder {
                final LinearLayout box;
                final TextView title, sub;
                H(LinearLayout v) {
                    super(v);
                    box = v;
                    title = (TextView) v.getChildAt(0);
                    sub = (TextView) v.getChildAt(1);
                }
            }

            @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
                LinearLayout box = Ui.col(c);
                Ui.pad(box, 13, 8, 13, 8);
                box.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
                TextView title = Ui.text(c, "", 14, Ui.TEXT, true);
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                TextView sub = Ui.text(c, "", 10, Ui.DIM, false);
                sub.setSingleLine(true);
                sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                box.addView(title);
                box.addView(sub);
                Ui.focusable(box);
                Dialogs.jumpRight(box, closeBtn);
                return new H(box);
            }

            @Override public void onBindViewHolder(final H h, int position) {
                final Row row = rows.get(position);
                h.title.setText(row.title);
                h.sub.setText(row.sub == null ? "" : row.sub);
                h.sub.setVisibility(row.sub == null || row.sub.isEmpty()
                        ? View.GONE : View.VISIBLE);
                h.box.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { choose(row); }
                });
            }

            @Override public int getItemCount() { return rows.size(); }
        }
    }
}
