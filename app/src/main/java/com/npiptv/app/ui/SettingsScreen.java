package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.R;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Sport;
import com.npiptv.app.data.UpdateChecker;
import com.npiptv.app.data.Util;

import java.util.ArrayList;
import java.util.List;

/** Settings: account, look, playback, parental controls and data. */
public class SettingsScreen implements Screen {
    public interface Listener {
        void onAppearanceChanged();
        void onOpenSetup();
    }

    private final Context c;
    private final Listener listener;
    private final LinearLayout root;
    /** Left column; the marked tab decides what {@link #body} shows. */
    private final LinearLayout left, tabs;
    private final ScrollView scroll;
    private final LinearLayout body;

    public SettingsScreen(Context c, Listener l) {
        this.c = c;
        this.listener = l;
        root = Ui.row(c, 0);
        root.setBackgroundColor(Ui.BG);
        left = Ui.col(c);
        left.setBackgroundColor(Ui.BG_SOFT);
        Ui.pad(left, 12, 22, 12, 12);
        LinearLayout title = Ui.row(c, 8);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(Ui.dp(c, 10), 0, 0, Ui.dp(c, 14));
        title.addView(Ui.icon(c, R.drawable.ic_settings, 18, Ui.accent(c)));
        title.addView(Ui.text(c, Lang.t("Settings"), 19, Ui.TEXT, true));
        left.addView(title);
        ScrollView tabScroll = new ScrollView(c);
        tabScroll.setVerticalScrollBarEnabled(false);
        tabScroll.setFocusable(false);
        tabs = Ui.col(c);
        tabScroll.addView(tabs);
        left.addView(tabScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(left, new LinearLayout.LayoutParams(
                Ui.dp(c, Ui.isCompact(c) ? 180 : 220), ViewGroup.LayoutParams.MATCH_PARENT));
        scroll = new ScrollView(c);
        scroll.setFocusable(false);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Ui.BG);
        body = Ui.col(c);
        Ui.pad(body, 28, 22, 28, 28);
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        buildTabs();
    }

    @Override public View view() { return root; }
    @Override public View side() { return left; }

    /** Store.settingsVersion() of the page on screen; -1 = nothing built yet. */
    private int builtVersion = -1;

    @Override public void onResume() {
        // Rebuilding the whole page is only needed when a setting changed meanwhile.
        if (builtVersion == App.get().store.settingsVersion() && body.getChildCount() > 0) return;
        rebuild();
    }

    /**
     * Rebuilds the page but keeps the focused row and the scroll position, so a
     * change (e.g. buffer "Stor", "Visa igen") does not throw the remote back to the top.
     */
    private void rebuild() {
        View cur = body.findFocus();
        int focusIndex = -1;
        String focusKey = null;
        if (cur != null) {
            java.util.ArrayList<View> before = body.getFocusables(View.FOCUS_DOWN);
            focusIndex = before.indexOf(cur);
            focusKey = labelOf(cur);
        }
        final int scrollY = scroll.getScrollY();
        rebuildContent();
        if (focusIndex < 0) {
            if (body.getChildCount() > 0 && scrollY > 0) {
                scroll.post(new Runnable() {
                    @Override public void run() { scroll.scrollTo(0, scrollY); }
                });
            }
            return;
        }
        java.util.ArrayList<View> after = body.getFocusables(View.FOCUS_DOWN);
        View target = null;
        if (focusKey != null && !focusKey.isEmpty()) {
            // Prefer the same row by its label; nearest to the old position wins.
            int best = Integer.MAX_VALUE;
            for (int i = 0; i < after.size(); i++) {
                if (focusKey.equals(labelOf(after.get(i)))
                        && Math.abs(i - focusIndex) < best) {
                    best = Math.abs(i - focusIndex);
                    target = after.get(i);
                }
            }
        }
        if (target == null && !after.isEmpty()) {
            target = after.get(Math.min(focusIndex, after.size() - 1));
        }
        final View focusTarget = target;
        scroll.scrollTo(0, scrollY);
        scroll.post(new Runnable() {
            @Override public void run() {
                scroll.scrollTo(0, scrollY);
                if (focusTarget != null) focusTarget.requestFocus();
            }
        });
    }

    /** First text found in a row, used to find the same row after a rebuild. */
    private static String labelOf(View v) {
        if (v instanceof android.widget.TextView) {
            CharSequence t = ((android.widget.TextView) v).getText();
            return t == null ? "" : t.toString();
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                String s = labelOf(g.getChildAt(i));
                if (s != null && !s.isEmpty()) return s;
            }
        }
        return "";
    }

    private static final String[] TABS = {Lang.t("Account"), Lang.t("Appearance"), Lang.t("Playback"), Lang.t("Filters and lock"),
            Lang.t("Sports and guide"), Lang.t("Data"), Lang.t("About and updates")};
    /** Static: a new colour rebuilds the whole shell, and the user should stay on the same tab. */
    private static int tab;

    private void buildTabs() {
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            final TextView t = Ui.text(c, TABS[i], 14, Ui.DIM, false);
            Ui.pad(t, 12, 10, 12, 10);
            t.setSingleLine(true);
            t.setBackground(Ui.stateBg(c, 0x00000000, Ui.alpha(Ui.accent(c), 0x40), 8, 0, 0));
            Ui.focusable(t);
            t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override public void onFocusChange(View v, boolean hasFocus) {
                    if (hasFocus) showTab(index);
                }
            });
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    showTab(index);
                    Ui.focusFirst(body);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(c, 2);
            tabs.addView(t, lp);
        }
        markTab();
    }

    private void markTab() {
        for (int i = 0; i < TABS.length; i++) {
            TextView t = (TextView) tabs.getChildAt(i);
            t.setSelected(i == tab);
            t.setTextColor(i == tab ? Ui.TEXT : Ui.DIM);
        }
    }

    private void showTab(int index) {
        if (index == tab) return;
        tab = index;
        markTab();
        rebuildContent();
        scroll.scrollTo(0, 0);
    }

    /** The row that changed the look: the whole shell is rebuilt and the focus goes back there. */
    private static String returnTo;

    @Override public boolean onEnter() {
        String label = returnTo;
        returnTo = null;
        if (label != null) for (View v : body.getFocusables(View.FOCUS_DOWN)) {
            if (label.equals(labelOf(v))) return v.requestFocus();
        }
        return tabs.getChildAt(tab).requestFocus();
    }

    @Override public boolean onBack() { return body.hasFocus() && onEnter(); }

    @Override public boolean onKey(android.view.KeyEvent e) {
        if (e.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
        if (e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && tabs.hasFocus()) {
            Ui.focusFirst(body);
            return true;
        }
        if (e.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_LEFT && body.hasFocus()) {
            // Colours lie side by side: LEFT walks through them first.
            View next = android.view.FocusFinder.getInstance()
                    .findNextFocus(body, body.findFocus(), View.FOCUS_LEFT);
            return next == null && onEnter();
        }
        return false;
    }

    private void rebuildContent() {
        builtVersion = App.get().store.settingsVersion();
        // Otherwise Android hands the focus of the removed row to the first tab, which opens it.
        if (body.hasFocus()) tabs.getChildAt(tab).requestFocus();
        body.removeAllViews();
        body.addView(Ui.text(c, TABS[tab], 22, Ui.TEXT, true));
        Models.Profile p = null;
        try { p = App.get().store.active(); } catch (Exception ignored) {}
        switch (tab) {
            case 0: buildSource(p); break;
            case 1: buildLook(); break;
            case 2: buildPlayback(); break;
            case 3: buildFilters(); break;
            case 4: buildSport(p); break;
            case 5: buildData(); break;
            default: buildAbout();
        }
    }

    private void buildSource(Models.Profile p) {
        LinearLayout account = card();
        if (p != null) {
            TextView name = Ui.text(c, p.name == null || p.name.isEmpty() ? Lang.t("My account") : p.name,
                    17, Ui.TEXT, true);
            Ui.pad(name, 10, 4, 10, 0);
            account.addView(name);
            account.addView(note(p.isXtream()
                    ? "Xtream Codes  ·  " + p.server
                    : Lang.t("M3U playlist  ·  ") + shorten(p.m3uUrl)));
            account.addView(actionRow(Lang.t("Edit the account"), new Runnable() {
                @Override public void run() { editSource(); }
            }));
        } else {
            account.addView(Ui.text(c, Lang.t("No account selected"), 15, Ui.DIM, false));
        }
        account.addView(actionRow(Lang.t("Switch or add account"), new Runnable() {
            @Override public void run() { listener.onOpenSetup(); }
        }));
        account.addView(actionRow(Lang.t("Reload channels and guide"), new Runnable() {
            @Override public void run() {
                clearThen(new Runnable() {
                    @Override public void run() {
                        try {
                            App.get().useProfile(App.get().store.active());
                        } catch (Exception ignored) {}
                        Dialogs.info(c, Lang.t("Done"), Lang.t("The lists are cleared and are being loaded again."));
                    }
                });
            }
        }));

        account.addView(toggle(Lang.t("Tidy the channel list automatically"), App.get().store.tidyList(), new Value() {
            @Override public void set(boolean v) { App.get().store.setTidyList(v); App.get().tidy(); }
        }));
        final TextView tidied = note(Lang.t("Removes |SE|, VIP and RAW from the names, hides duplicates and broken channels ")
                + Lang.t("and fills in logos and guide data."));
        account.addView(tidied);
        final com.npiptv.app.data.Source src = App.get().source;
        if (src != null && App.get().store.tidyList()) App.get().bg(new App.Job<int[]>() {
            @Override public int[] run() { return src.tidyStats(); }
        }, new App.Done<int[]>() {
            @Override public void done(int[] n, Exception e) {
                if (n != null && n[0] + n[1] + n[2] + n[3] > 0) tidied.setText(n[0] + Lang.n(n[0], " names tidied. Hidden: ") + n[1]
                        + Lang.n(n[1], " duplicates, ") + n[2] + Lang.n(n[2], " broken, ") + n[3] + Lang.n(n[3], " headings."));
            }
        });

        section("HOST");
        LinearLayout fallback = card();
        fallback.addView(toggle(Lang.t("Switch host automatically when it does not answer"),
                App.get().store.streamFallback(), new Value() {
                    @Override public void set(boolean v) {
                        App.get().store.setStreamFallback(v);
                        if (fallbackInfo != null) fallbackInfo.setText(fallbackInfo());
                    }
                }));
        fallback.addView(actionRow(Lang.t("Add or remove host"), new Runnable() {
            @Override public void run() { manageFallbackHosts(); }
        }));
        fallback.addView(actionRow(Lang.t("Test all hosts"), new Runnable() {
            @Override public void run() { testHosts(); }
        }));
        fallbackInfo = note(fallbackInfo());
        fallback.addView(fallbackInfo);

        section("PROXY");
        LinearLayout proxy = card();
        proxy.addView(valueRow(Lang.t("Own proxy (HTTP or SOCKS5)"), ProxyEditor.summary(), new Runnable() {
            @Override public void run() {
                ProxyEditor.open(c, new Runnable() { @Override public void run() { rebuild(); } });
            }
        }));
        proxy.addView(note(Lang.t("Channels, movies and lists are loaded through the proxy. If it does not answer everything stops, the app never goes around it.")));
    }

    private void buildLook() {
        LinearLayout look = card();
        look.addView(valueRow(Lang.t("Language"), languageName(), new Runnable() {
            @Override public void run() { ((MainActivity) c).chooseLanguage(); }
        }));
        look.addView(Ui.text(c, Lang.t("Colour theme"), 14, Ui.TEXT, true));
        LinearLayout themes = Ui.row(c, 8);
        themes.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 12));
        final int activeTheme = App.get().store.themeIndex();
        for (int t = 0; t < Ui.THEME_NAMES.length; t++) {
            final int index = t;
            LinearLayout item = Ui.col(c);
            item.setGravity(Gravity.CENTER);
            LinearLayout sw = Ui.row(c, 4);
            sw.setGravity(Gravity.CENTER);
            sw.setBackground(Ui.shape(Ui.themeColor(index, 0), 8, c,
                    index == activeTheme ? Ui.TEXT : Ui.themeColor(index, 4), index == activeTheme ? 2 : 1));
            for (int color : new int[]{Ui.themeColor(index, 2), Ui.themeColor(index, 3),
                    Ui.ACCENTS[Ui.THEME_ACCENT + index]}) {
                View part = new View(c);
                part.setBackground(Ui.shape(color, 4, c, 0, 0));
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 22));
                plp.leftMargin = plp.rightMargin = Ui.dp(c, 2);
                sw.addView(part, plp);
            }
            item.addView(sw, new LinearLayout.LayoutParams(Ui.dp(c, 74), Ui.dp(c, 40)));
            TextView label = Ui.text(c, Ui.THEME_NAMES[index], 12,
                    index == activeTheme ? Ui.TEXT : Ui.DIM, index == activeTheme);
            label.setPadding(0, Ui.dp(c, 3), 0, 0);
            item.addView(label);
            Ui.pad(item, 6, 6, 6, 6);
            item.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
            Ui.focusable(item);
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    App.get().store.setThemeIndex(index);
                    App.get().store.setAccentIndex(Ui.THEME_ACCENT + index);
                    returnTo = Ui.THEME_NAMES[index];
                    listener.onAppearanceChanged();
                }
            });
            themes.addView(item);
        }
        look.addView(themes);
        look.addView(Ui.text(c, Lang.t("Colour of buttons and highlights"), 14, Ui.TEXT, true));
        LinearLayout swatches = null;
        final int active = App.get().store.accentIndex();
        for (int i = 0; i < Ui.ACCENTS.length; i++) {
            final int index = i;
            if (i % 7 == 0) {
                swatches = Ui.row(c, 2);
                swatches.setPadding(0, Ui.dp(c, 4), 0, 0);
                look.addView(swatches);
            }
            LinearLayout sw = Ui.col(c);
            sw.setGravity(Gravity.CENTER);
            sw.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD, 99, 0, 0));
            TextView dot = Ui.text(c, "", 1, 0, false);
            dot.setBackground(Ui.shape(Ui.ACCENTS[i], 99, c,
                    index == active ? 0xFFFFFFFF : 0x22FFFFFF, index == active ? 3 : 1));
            sw.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 34), Ui.dp(c, 34)));
            TextView label = Ui.text(c, Ui.ACCENT_NAMES[i], 12,
                    index == active ? Ui.TEXT : Ui.DIM, index == active);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, Ui.dp(c, 4), 0, 0);
            sw.addView(label);
            sw.setPadding(Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 6));
            Ui.focusable(sw);
            sw.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    App.get().store.setAccentIndex(index);
                    returnTo = Ui.ACCENT_NAMES[index];
                    listener.onAppearanceChanged();
                }
            });
            swatches.addView(sw, new LinearLayout.LayoutParams(Ui.dp(c, 78), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        look.addView(toggle(Lang.t("Show the clock in the menu"), App.get().store.showClock(),
                new Value() {
                    @Override public void set(boolean v) {
                        App.get().store.setShowClock(v);
                        returnTo = Lang.t("Show the clock in the menu");
                        listener.onAppearanceChanged();
                    }
                }));
    }

    private void buildPlayback() {
        LinearLayout play = card();
        play.addView(toggle(Lang.t("Resume where you stopped"), App.get().store.resumeEnabled(),
                new Value() {
                    @Override public void set(boolean v) { App.get().store.setResume(v); }
                }));
        play.addView(toggle(Lang.t("Play the next episode automatically"), App.get().store.autoplayNext(),
                new Value() {
                    @Override public void set(boolean v) { App.get().store.setAutoplayNext(v); }
                }));
        play.addView(toggle(Lang.t("Own channel numbers"), App.get().store.ownNumbersOn(),
                new Value() {
                    @Override public void set(boolean v) { App.get().store.setOwnNumbersOn(v); }
                }));
        play.addView(note(Lang.t("Hold OK on a favourite channel and give it a number for the remote. When this is off, the number keys work as usual.")));
        play.addView(toggle(Lang.t("Even volume on all channels"), App.get().store.evenVolume(),
                new Value() {
                    @Override public void set(boolean v) { App.get().store.setEvenVolume(v); }
                }));
        play.addView(toggle(Lang.t("Matches closer to live"), App.get().store.lowDelay(),
                new Value() {
                    @Override public void set(boolean v) { App.get().store.setLowDelay(v); }
                }));
        play.addView(toggle(Lang.t("Auto Frame Rate (smoother motion)"), App.get().store.matchFrameRate(),
                new Value() {
                    @Override public void set(boolean v) { App.get().store.setMatchFrameRate(v); }
                }));
        play.addView(valueRow(Lang.t("Subtitles from OpenSubtitles"),
                App.get().store.subtitleKey().isEmpty() ? Lang.t("No key") : Lang.t("Key saved"), new Runnable() {
            @Override public void run() {
                Dialogs.promptOptional(c, "OpenSubtitles", Lang.t("API key from opensubtitles.com, free account"),
                        App.get().store.subtitleKey(), false, new Dialogs.TextOk() {
                    @Override public void ok(String value) {
                        App.get().store.setSubtitleKey(value);
                        rebuild();
                    }
                });
            }
        }));
        for (int i = 0; i < SubtitleLook.PARTS.length; i++) {
            final int part = i;
            play.addView(valueRow(Lang.t("Subtitle style: ") + SubtitleLook.NAMES[i].toLowerCase(java.util.Locale.ROOT), SubtitleLook.value(i), new Runnable() {
                @Override public void run() {
                    SubtitleLook.choose(c, part, new Runnable() { @Override public void run() { rebuild(); } }, null);
                }
            }));
        }
        final String[] buffers = com.npiptv.app.data.Store.BUFFER_LABELS;
        play.addView(valueRow(Lang.t("Buffer (more means fewer stutters)"), buffers[App.get().store.bufferIndex()], new Runnable() {
            @Override public void run() {
                Dialogs.choose(c, Lang.t("Buffer (more means fewer stutters)"), buffers, new Dialogs.Pick() {
                    @Override public void pick(int index, String value) {
                        App.get().store.setBufferIndex(index);
                        rebuild();
                    }
                });
            }
        }));
        final String[] disks = com.npiptv.app.data.Store.DISK_CACHE_LABELS;
        play.addView(valueRow(Lang.t("Space for saved video"), disks[App.get().store.diskCacheIndex()], new Runnable() {
            @Override public void run() {
                Dialogs.choose(c, Lang.t("Space for saved video"), disks, new Dialogs.Pick() {
                    @Override public void pick(int index, String value) {
                        App.get().store.setDiskCacheIndex(index);
                        rebuild();
                    }
                });
            }
        }));
        play.addView(note(Lang.t("A larger buffer means fewer stutters. A paused movie or episode goes on loading to the device and is removed afterwards. At least 1 GB is always left free. ")
                + Lang.t("A change to the space for saved video applies the next time the app starts.")));
    }

    private void buildFilters() {
        LinearLayout filters = card();
        String filter = App.get().store.categoryFilter();
        filters.addView(valueRow(Lang.t("Only show groups with the words"), filter.isEmpty() ? Lang.t("All groups") : filter, new Runnable() {
            @Override public void run() {
                Dialogs.promptOptional(c, Lang.t("Only show groups with the words"),
                        Lang.t("US, SE, UK  (empty = show all)"),
                        App.get().store.categoryFilter(), false, new Dialogs.TextOk() {
                            @Override public void ok(String value) {
                                App.get().store.setCategoryFilter(value);
                                Dialogs.info(c, Lang.t("Saved"),
                                        value.trim().isEmpty() ? Lang.t("All groups are shown again.")
                                                : Lang.t("Showing groups that contain: ") + value);
                                rebuild();
                            }
                        });
            }
        }));
        filters.addView(hiddenRow("cat", Lang.t("Hidden groups")));
        filters.addView(hiddenRow("live", Lang.t("Hidden channels")));
        filters.addView(hiddenRow("movie", Lang.t("Hidden movies")));
        filters.addView(hiddenRow("series", Lang.t("Hidden series")));
        filters.addView(note(Lang.t("Hold OK on a group or channel in the lists to hide it.")));

        section(Lang.t("PARENTAL LOCK"));
        LinearLayout parent = card();
        final Switch lock = new Switch(c);
        parent.addView(toggleRow(Lang.t("Parental lock"), lock));
        lock.setChecked(App.get().store.parentalEnabled());
        lock.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                boolean is = App.get().store.parentalEnabled();
                if (isChecked == is) return;
                lock.setChecked(is);   // until the PIN is right
                setParental(lock, isChecked);
            }
        });
        parent.addView(actionRow(Lang.t("Change PIN code"), new Runnable() {
            @Override public void run() { changePin(); }
        }));
        parent.addView(note(Lang.t("Hides groups with adult content. The PIN code is needed once per app start to play, ")
                + Lang.t("and to turn off the lock.")));
    }

    private void buildSport(final Models.Profile profile) {
        LinearLayout sport = card();
        sport.addView(valueRow(Lang.t("Sports in the guide"), sportSectionsLabel(), new Runnable() {
            @Override public void run() { chooseSportSections(); }
        }));
        String epgUrl = profile == null ? "" : profile.epgUrl;
        sport.addView(valueRow(Lang.t("TV guide (EPG)"), epgUrl == null || epgUrl.isEmpty()
                ? Lang.t("The provider's") : epgUrl, new Runnable() {
            @Override public void run() { chooseEpgPreset(); }
        }));
        sport.addView(actionRow(Lang.t("Enter your own guide link"), new Runnable() {
            @Override public void run() {
                Dialogs.promptOptional(c, Lang.t("Guide link (EPG)"), Lang.t("https://.../xmltv.xml  (empty = the provider's)"),
                        profile == null ? "" : profile.epgUrl, false, new Dialogs.TextOk() {
                            @Override public void ok(String typed) {
                                String value = Util.webAddress(typed);
                                if (value.isEmpty() && !typed.isEmpty()) {
                                    Dialogs.info(c, Lang.t("The address is not correct"), Lang.t("Write it like http://server.com/xmltv.xml"));
                                    return;
                                }
                                App.get().store.setActiveEpgUrl(value);
                                Models.Profile active = App.get().store.active();
                                if (active != null) App.get().useProfile(active);
                                Dialogs.info(c, Lang.t("The guide is saved"), value.isEmpty()
                                        ? Lang.t("Using the provider's guide again.")
                                        : Lang.t("The new guide is loading in the background."));
                                rebuild();
                            }
                        });
            }
        }));
    }

    private void buildData() {
        LinearLayout data = card();
        data.addView(toggle(Lang.t("Load movies and series in the background"), App.get().store.bgCatalog(),
                new Value() {
                    @Override public void set(boolean v) { App.get().store.setBgCatalog(v); }
                }));
        data.addView(note(Lang.t("Movies and Series then open at once. Turn it off if the TV is slow.")));
        data.addView(actionRow(Lang.t("Back up or restore"), new Runnable() {
            @Override public void run() {
                BackupDialog.open(c, new Runnable() {
                    @Override public void run() {
                        App.get().useProfile(App.get().store.active());
                        listener.onAppearanceChanged();
                    }
                });
            }
        }));
        data.addView(note(Lang.t("Accounts, favourites, hidden groups, your own match channels and settings. ")
                + Lang.t("Saved on your phone and can be put on a new TV. The PIN code is not included, so turn the parental lock on again afterwards.")));
        data.addView(actionRow(Lang.t("Clear continue watching"), new Runnable() {
            @Override public void run() {
                Dialogs.confirm(c, Lang.t("Clear continue watching"), Lang.t("The app forgets where you stopped in all movies and series."), new Runnable() {
                    @Override public void run() {
                        App.get().store.clearProgress();
                        Dialogs.info(c, Lang.t("Done"), Lang.t("Continue watching has been cleared."));
                    }
                });
            }
        }));
        data.addView(actionRow(Lang.t("Clear saved pictures"), new Runnable() {
            @Override public void run() {
                Images.clear();
                Dialogs.info(c, Lang.t("Done"), Lang.t("The saved pictures have been cleared."));
            }
        }));
        final TextView diskInfo = note(diskCacheText());
        data.addView(actionRow(Lang.t("Remove saved video"), new Runnable() {
            @Override public void run() {
                // A running player (full screen or the small preview) reads from the
                // same cache; closing it underneath would break playback.
                if (App.playerOpen || MiniPlayer.isVisible()) {
                    Dialogs.info(c, Lang.t("The player is running"),
                            Lang.t("Close the player first, then the saved video can be removed."));
                    return;
                }
                App.get().bg(new App.Job<Void>() {
                    @Override public Void run() { com.npiptv.app.data.MediaCache.clear(c); return null; }
                }, new App.Done<Void>() {
                    @Override public void done(Void v, Exception e) {
                        diskInfo.setText(diskCacheText());
                        Dialogs.info(c, Lang.t("Done"), Lang.t("The saved video has been removed."));
                    }
                });
            }
        }));
        data.addView(diskInfo);
        data.addView(actionRow(Lang.t("Reset everything"), new Runnable() {
            @Override public void run() {
                Dialogs.confirm(c, Lang.t("Reset everything"),
                        Lang.t("Accounts, favourites, history and settings will be removed. This cannot be undone."),
                        new Runnable() {
                            @Override public void run() {
                                HealthTest.get(c).stop();
                                App.get().store.clearAllData();
                                App.get().source = null;
                                Images.clear();
                                listener.onOpenSetup();
                            }
                        });
            }
        }));
    }

    /** The page where the giver chooses the amount. Empty = no row in the settings. */
    private static final String DONATE_URL = "";

    private static String languageName() {
        for (String[] l : Lang.ALL) if (l[0].equals(Lang.current())) return l[1];
        return "";
    }

    private void buildAbout() {
        LinearLayout about = card();
        String version = "";
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0);
            version = pi.versionName + " (" + pi.versionCode + ")";
        } catch (Exception ignored) {}
        about.addView(valueRow(Lang.t("Check for updates"), version, new Runnable() {
            @Override public void run() { checkForUpdate(); }
        }));
        final String savedNotes = App.get().store.updateNotes();
        if (savedNotes != null && !savedNotes.trim().isEmpty()) {
            about.addView(actionRow(Lang.t("What is new"), new Runnable() {
                @Override public void run() {
                    String v = App.get().store.updateNotesVersion();
                    Dialogs.details(c, v.isEmpty() ? Lang.t("What is new") : Lang.t("What is new in ") + v, "",
                            savedNotes, null, null, null, null);
                }
            }));
        }
        View report = actionRow(Lang.t("Show the latest error report"), new Runnable() {
            @Override public void run() {
                StringBuilder sb = new StringBuilder();
                try {
                    Models.Profile p = App.get().store.active();
                    if (p != null) {
                        sb.append(Lang.t("Account: ")).append(p.isXtream() ? "Xtream" : "M3U").append("\n");
                        sb.append("Server: ").append(Util.hostOf(Util.normalizeServer(p.server))).append("\n");
                    } else {
                        sb.append(Lang.t("Account: none selected\n"));
                    }
                } catch (Exception ignored) {}
                sb.append("\n");
                String err = readFile(new java.io.File(c.getFilesDir(), "last_error.txt"), 8000);
                // The file is written in the background: the in-memory line is authoritative.
                String mem = App.lastError;
                if (mem != null && !mem.isEmpty() && !err.contains(mem)) {
                    err = err.isEmpty() ? mem : err + "\n" + mem;
                }
                sb.append(err.isEmpty() ? Lang.t("No errors from the provider.\n") : Lang.t("Latest errors from the provider:\n") + err + "\n");
                String crash = readFile(new java.io.File(c.getFilesDir(), "last_crash.txt"), 8000);
                sb.append(crash.isEmpty() ? Lang.t("The app has not crashed.") : Lang.t("Latest crash:\n") + crash);
                Dialogs.details(c, Lang.t("Error report"), "", sb.toString(), null, null, null, null);
            }
        });
        about.addView(report);
        if (!DONATE_URL.isEmpty()) about.addView(actionRow(Lang.t("Support the app"), new Runnable() {
            @Override public void run() {
                Dialogs.confirm(c, Lang.t("Support the app"), Lang.t("The app is free. If you like it you can give any amount you want at:")
                        + "\n\n" + DONATE_URL.replace("https://", "") + "\n\n" + Lang.t("On a TV: open the address on your phone. OK opens it here."), new Runnable() {
                    @Override public void run() {
                        try {
                            c.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(DONATE_URL)));
                        } catch (android.content.ActivityNotFoundException e) {
                            Dialogs.info(c, Lang.t("Support the app"), Lang.t("There is no browser here. Open the address on your phone."));
                        }
                    }
                });
            }
        }));
        about.addView(note(Lang.t("NP IPTV is an independent TV client. The content comes from your own provider.")));
    }

    /* ---- manual update check ---- */

    private void checkForUpdate() {
        final Dialogs.Status st = Dialogs.status(c, Lang.t("Check for updates"), Lang.t("Searching…"), null);
        App.get().bg(new App.Job<UpdateChecker.Info>() {
            @Override public UpdateChecker.Info run() { return UpdateChecker.fetch(); }
        }, new App.Done<UpdateChecker.Info>() {
            @Override public void done(final UpdateChecker.Info info, Exception error) {
                if (!st.isShowing()) return;
                st.dismiss();
                if (info == null) {
                    String why = error != null ? error.getMessage() : UpdateChecker.lastError;
                    Dialogs.info(c, Lang.t("Check for updates"), Lang.t("Could not load the update information.")
                            + (why == null || why.isEmpty() ? "" : "\n\n" + why));
                    return;
                }
                String current = UpdateChecker.installedVersionName(c);
                if (info.versionCode <= UpdateChecker.installedVersionCode(c)) {
                    Dialogs.info(c, Lang.t("Check for updates"), Lang.t("You have the latest version (") + current + ").");
                    return;
                }
                String meta = Lang.t("Installed: ") + current
                        + (info.size > 0 ? "  ·  " + String.format(java.util.Locale.ROOT, "%.1f MB",
                        info.size / 1048576.0) : "")
                        + (info.mandatory ? Lang.t("  ·  Required") : "");
                String notes = info.notes == null || info.notes.isEmpty() ? Lang.t("No description.") : info.notes;
                Dialogs.details(c, "Version " + info.versionName + Lang.t(" is available"), meta, notes,
                        Lang.t("Update"), new Runnable() {
                            @Override public void run() { downloadUpdate(info); }
                        }, null, null);
            }
        });
    }

    private void downloadUpdate(final UpdateChecker.Info info) {
        final Dialogs.Status st = Dialogs.status(c, Lang.t("Update to ") + info.versionName,
                Lang.t("Downloading … 0 %"), null);
        final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        // Covers "Stäng", back button and any other dismissal while downloading.
        st.dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) { cancelled.set(true); }
        });
        App.get().bg(new App.Job<java.io.File>() {
            @Override public java.io.File run() {
                return UpdateChecker.download(info, new UpdateChecker.ProgressListener() {
                    @Override public void onProgress(final int percent) {
                        App.get().ui(new Runnable() {
                            @Override public void run() {
                                if (st.isShowing()) st.set(Lang.t("Downloading … ") + percent + " %");
                            }
                        });
                    }
                }, new UpdateChecker.CancelCheck() {
                    @Override public boolean isCancelled() { return cancelled.get(); }
                });
            }
        }, new App.Done<java.io.File>() {
            @Override public void done(java.io.File apk, Exception error) {
                if (!st.isShowing() || cancelled.get()) return;
                st.dismiss();
                if (c instanceof android.app.Activity) {
                    android.app.Activity a = (android.app.Activity) c;
                    if (a.isFinishing() || (android.os.Build.VERSION.SDK_INT >= 17 && a.isDestroyed())) return;
                }
                if (apk == null) {
                    String why = error != null ? error.getMessage() : UpdateChecker.lastError;
                    Dialogs.info(c, Lang.t("Update failed"),
                            why == null || why.isEmpty() ? Lang.t("Unknown error.") : why);
                    return;
                }
                if (!UpdateChecker.install(c, apk)) {
                    Dialogs.info(c, "Installation", UpdateChecker.lastError);
                }
            }
        });
    }

    private static String readFile(java.io.File f, int max) {
        try {
            if (!f.exists() || f.length() == 0) return "";
            byte[] data = new byte[(int) Math.min(f.length(), max)];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int off = 0, n;
            while (off < data.length && (n = in.read(data, off, data.length - off)) > 0) off += n;
            in.close();
            return new String(data, "UTF-8").trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** Empties the catalogue of the current source off the UI thread, then runs {@code after}. */
    private void clearThen(final Runnable after) {
        final com.npiptv.app.data.Source old = App.get().source;
        App.get().bg(new App.Job<Void>() {
            @Override public Void run() { if (old != null) old.clearCache(); return null; }
        }, new App.Done<Void>() {
            @Override public void done(Void v, Exception e) { if (after != null) after.run(); }
        });
    }

    /** Edit host/name/credentials of the active source without reinstalling. */
    private void editSource() {
        final Models.Profile p;
        try { p = App.get().store.active(); } catch (Exception e) { return; }
        if (p == null) return;
        SourceEditor.edit(c, p, new SourceEditor.Done() {
            @Override public void done(Models.Profile edited) {
                // A new password is still the same catalogue: clearing it would race with the new source.
                boolean hostChanged = !com.npiptv.app.data.XtreamSource.cacheKeyFor(edited)
                        .equals(com.npiptv.app.data.XtreamSource.cacheKeyFor(p));
                App.get().store.updateActiveProfile(edited);
                if (hostChanged) clearThen(null);
                try {
                    App.get().useProfile(edited);
                } catch (Exception ignored) {}
                Dialogs.info(c, Lang.t("The account is updated"),
                        edited.name + "\n" + (edited.isXtream()
                                ? edited.server : shorten(edited.m3uUrl))
                                + (hostChanged ? Lang.t("\n\nThe channels are being loaded again.") : ""));
                listener.onAppearanceChanged();
            }
        });
    }

    private interface Value { void set(boolean v); }

    private String sportSectionsLabel() {
        java.util.Set<String> selected = sportSectionSet();
        StringBuilder sb = new StringBuilder();
        for (String id : Sport.IDS) {
            if (!selected.contains(id)) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(Sport.label(id));
        }
        return sb.length() == 0 ? Lang.t("None selected") : sb.toString();
    }

    private void chooseEpgPreset() {
        final String[] names = {
                Lang.t("The provider's guide"),
                Lang.t("EPGshare – Sweden (SE1)"),
                Lang.t("EPGshare – United Kingdom (UK1)"),
                "EPGshare – USA (US2)",
                Lang.t("EPGshare – Norway (NO1)"),
                Lang.t("EPGshare – Denmark (DK1)"),
                "EPGshare – Finland (FI1)",
                Lang.t("EPGshare – US sports (US_SPORTS1)")
        };
        final String[] urls = {
                "",
                "https://epgshare01.online/epgshare01/epg_ripper_SE1.xml.gz",
                "https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz",
                "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz",
                "https://epgshare01.online/epgshare01/epg_ripper_NO1.xml.gz",
                "https://epgshare01.online/epgshare01/epg_ripper_DK1.xml.gz",
                "https://epgshare01.online/epgshare01/epg_ripper_FI1.xml.gz",
                "https://epgshare01.online/epgshare01/epg_ripper_US_SPORTS1.xml.gz"
        };
        Dialogs.choose(c, Lang.t("Choose guide"), names, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index < 0 || index >= urls.length) return;
                App.get().store.setActiveEpgUrl(urls[index]);
                Models.Profile active = App.get().store.active();
                if (active != null) App.get().useProfile(active);
                Dialogs.info(c, Lang.t("The guide is selected"), index == 0
                        ? Lang.t("Using the provider's guide.")
                        : Lang.t("The guide is loading in the background: ") + names[index]);
                rebuild();
            }
        });
    }

    private java.util.Set<String> sportSectionSet() {
        java.util.Set<String> set = new java.util.HashSet<>();
        String csv = App.get().store.sportSections();
        if (csv != null) {
            for (String s : csv.split(",")) {
                s = s.trim();
                if (!s.isEmpty()) set.add(s);
            }
        }
        if (set.isEmpty()) set.add("football");
        return set;
    }

    private void chooseSportSections() {
        List<String> all = new ArrayList<>(java.util.Arrays.asList(Sport.IDS));
        all.remove("all");   // always there
        final String[] ids = all.toArray(new String[0]);
        final String[] labels = new String[ids.length];
        final boolean[] checked = new boolean[ids.length];
        java.util.Set<String> selected = sportSectionSet();
        for (int i = 0; i < ids.length; i++) {
            labels[i] = Sport.label(ids[i]);
            checked[i] = selected.contains(ids[i]);
        }
        Dialogs.checkList(c, Lang.t("Sports in the guide"), "", null, labels, checked, new Dialogs.CheckList() {
            @Override public void toggled(int index, boolean on) { checked[index] = on; }
            @Override public void cleared() {}
            @Override public void closed() {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < ids.length; i++) {
                    if (checked[i]) sb.append(sb.length() > 0 ? "," : "").append(ids[i]);
                }
                App.get().store.setSportSections(sb.length() == 0 ? "football" : sb.toString());
                rebuild();
            }
        });
    }

    private View hiddenRow(final String type, String label) {
        int n = App.get().store.hidden(type).size();
        return valueRow(label, n == 0 ? Lang.t("No") : String.valueOf(n), new Runnable() {
            @Override public void run() { showHidden(type); }
        });
    }

    private void showHidden(final String type) {
        final java.util.Map<String, String> map = App.get().store.hidden(type);
        if (map.isEmpty()) {
            Dialogs.info(c, Lang.t("Hidden"), Lang.t("Nothing is hidden here right now."));
            return;
        }
        final java.util.List<String> ids = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        labels.add(Lang.t("Show all (") + map.size() + ")");
        for (java.util.Map.Entry<String, String> e : map.entrySet()) {
            ids.add(e.getKey());
            labels.add(e.getValue());
        }
        Dialogs.choose(c, Lang.t("Show again"), labels.toArray(new String[0]), new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index == 0) App.get().store.clearHidden(type);
                else if (index - 1 < ids.size()) App.get().store.unhide(type, ids.get(index - 1));
                rebuild();
            }
        });
    }

    private interface PinOk { void ok(); }

    private void setParental(final Switch lock, final boolean on) {
        PinOk done = new PinOk() {
            @Override public void ok() {
                App.get().store.setParentalEnabled(on);
                lock.setChecked(on);
                Dialogs.info(c, Lang.t("Done"), on ? Lang.t("The parental lock is on.") : Lang.t("The parental lock is off."));
            }
        };
        if (App.get().store.pinHash().isEmpty()) newPin(Lang.t("Choose PIN code"), done);
        else askPin(Lang.t("Enter PIN"), done);
    }

    private void askPin(String title, final PinOk done) {
        Dialogs.prompt(c, title, Lang.t("PIN code"), true, new Dialogs.TextOk() {
            @Override public void ok(String value) {
                if (App.get().store.checkPin(value)) done.ok();
                else Dialogs.info(c, Lang.t("Wrong PIN"), Lang.t("The PIN code is not correct."));
            }
        });
    }

    private void newPin(String title, final PinOk done) {
        Dialogs.prompt(c, title, Lang.t("4–6 digits"), true, new Dialogs.TextOk() {
            @Override public void ok(String value) {
                if (!value.matches("\\d{4,6}")) {
                    Dialogs.info(c, Lang.t("The PIN code was not saved"), Lang.t("It must have 4–6 digits."));
                    return;
                }
                App.get().store.setPin(value);
                done.ok();
            }
        });
    }

    private void changePin() {
        final PinOk saved = new PinOk() {
            @Override public void ok() { Dialogs.info(c, Lang.t("Done"), Lang.t("The PIN code is saved.")); }
        };
        if (App.get().store.pinHash().isEmpty()) { newPin(Lang.t("Choose PIN code"), saved); return; }
        askPin(Lang.t("Enter current PIN"), new PinOk() {
            @Override public void ok() { newPin(Lang.t("Choose new PIN"), saved); }
        });
    }

    private TextView fallbackInfo;

    private String fallbackInfo() {
        int n = App.get().store.fallbackHosts().size();
        String base = n == 0
                ? Lang.t("Does your provider have several hosts (server addresses)? Add them here and the app switches by itself when one does not answer.")
                : n + (n == 1 ? Lang.t(" extra host added.") : Lang.n(n, " extra hosts added.")) + Lang.t(" Used for channels, movies, series, lists and guide.")
                + Lang.t(" The channel test counts a channel as working if any host answers.");
        if (!App.get().store.streamFallback()) base = Lang.t("Turned off. ") + base;
        return base;
    }

    private void addFallbackHost() {
        Dialogs.promptOptional(c, Lang.t("Add host"), "http://server.se:8080", "", false,
                new Dialogs.TextOk() {
                    @Override public void ok(String value) {
                        if (value == null || value.trim().isEmpty()) return;
                        if (Util.webAddress(value).isEmpty()) {
                            Dialogs.info(c, Lang.t("The address is not correct"), Lang.t("Write it like http://server.com:8080"));
                            return;
                        }
                        App.get().store.addFallbackHost(value);
                        if (fallbackInfo != null) fallbackInfo.setText(fallbackInfo());
                        testHosts();
                    }
                });
    }

    /** Asks the original and every reserve host; also clears or sets the "did not answer" mark. */
    private void testHosts() {
        final com.npiptv.app.data.Source source = App.get().source;
        final Models.Profile p = App.get().store.active();
        if (source == null || p == null) return;
        final java.util.List<String> hosts = App.get().store.fallbackHosts();
        hosts.add(0, p.isXtream() ? Util.normalizeServer(p.server) : Util.hostOf(p.m3uUrl));
        android.widget.Toast.makeText(c, Lang.t("Testing…"), android.widget.Toast.LENGTH_SHORT).show();
        App.get().bg(new App.Job<String>() {
            @Override public String run() {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < hosts.size(); i++) {
                    if (i > 0) sb.append("\n\n");
                    sb.append("Host " + (i + 1)).append(": ").append(source.testHost(hosts.get(i)));
                }
                return sb.toString();
            }
        }, new App.Done<String>() {
            @Override public void done(String v, Exception e) {
                Dialogs.info(c, Lang.t("Host test"), v == null ? Lang.t("The test could not be run.") : v);
            }
        });
    }

    private void manageFallbackHosts() {
        final java.util.List<String> hosts = App.get().store.fallbackHosts();
        String[] labels = new String[hosts.size() + 1];
        for (int i = 0; i < hosts.size(); i++) labels[i] = "Host " + (i + 2);
        labels[hosts.size()] = Lang.t("Add host…");
        Dialogs.choose(c, "Host", labels, new Dialogs.Pick() {
            @Override public void pick(int index, String value) {
                if (index >= hosts.size()) { addFallbackHost(); return; }
                final int i = index;
                Dialogs.confirm(c, "Host " + (i + 2),
                        hosts.get(i) + Lang.t("\n\nRemove this host?"),
                        new Runnable() {
                            @Override public void run() {
                                App.get().store.removeFallbackHost(i);
                                if (fallbackInfo != null) fallbackInfo.setText(fallbackInfo());
                            }
                        });
            }
        });
    }

    private void section(String label) {
        TextView t = Ui.text(c, label, 11, Ui.DIM, true);
        t.setLetterSpacing(0.16f);
        t.setPadding(0, Ui.dp(c, 18), 0, 0);
        body.addView(t);
    }

    /** A new card on the page. */
    private LinearLayout card() {
        LinearLayout l = Ui.col(c);
        l.setBackground(Ui.shape(Ui.BG_SOFT, 14, c, Ui.LINE, 1));
        Ui.pad(l, 12, 10, 12, 10);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(c, 10);
        body.addView(l, lp);
        return l;
    }

    private View toggle(String label, boolean checked, final Value setter) {
        final Switch sw = new Switch(c);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                setter.set(isChecked);
            }
        });
        return toggleRow(label, sw);
    }

    private View toggleRow(String label, final Switch sw) {
        LinearLayout row = Ui.row(c, 12);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Ui.pad(row, 10, 5, 10, 5);
        TextView t = Ui.text(c, label, 14, Ui.TEXT, false);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        // The whole row is the button: easier to see and hit with a remote.
        android.content.res.ColorStateList tint = new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Ui.accent(c), Ui.DIM});
        sw.setThumbTintList(tint);
        sw.setTrackTintList(tint.withAlpha(0x66));
        sw.setFocusable(false);
        sw.setClickable(false);
        row.addView(sw);
        row.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
        Ui.focusable(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.toggle(); }
        });
        return row;
    }

    private View actionRow(String label, Runnable action) { return valueRow(label, "", action); }

    /** Name to the left, current value to the right; OK changes it. */
    private View valueRow(String label, String value, final Runnable action) {
        LinearLayout row = Ui.row(c, 16);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Ui.pad(row, 10, 9, 10, 9);
        row.addView(Ui.text(c, label, 14, Ui.TEXT, false));
        TextView v = Ui.text(c, value, 12, Ui.DIM, false);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setGravity(Gravity.END);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
        Ui.focusable(row);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { action.run(); }
        });
        return row;
    }

    private TextView note(String text) {
        TextView t = Ui.text(c, text, 11, Ui.DIM, false);
        Ui.pad(t, 10, 4, 10, 6);
        return t;
    }

    private String diskCacheText() {
        long used = com.npiptv.app.data.MediaCache.space();
        long max = com.npiptv.app.data.MediaCache.maxBytes();
        if (max <= 0) max = App.get().store.diskCacheBytes();
        if (com.npiptv.app.data.MediaCache.maxBytes() <= 0) return Lang.t("The size is shown once something has been played.");
        return Lang.t("Saved video: ") + formatSize(used) + Lang.t(" of ") + formatSize(max);
    }

    private static String formatSize(long bytes) {
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024) return String.format(Lang.locale(), "%.1f GB", mb / 1024.0);
        return Math.round(mb) + " MB";
    }

    private static String shorten(String url) {
        if (url == null) return "";
        if (url.length() <= 52) return url;
        return url.substring(0, 49) + "…";
    }
}
