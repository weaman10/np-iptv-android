package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.widget.Toast;

import com.npiptv.app.App;
import com.npiptv.app.data.FootballFeed;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Sport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Pick a sport, then one of today's matches, to link a live channel to. */
public final class MatchPicker {
    private MatchPicker() {}

    public static void pick(final Context c, final Models.Channel ch,
                            final Runnable after) {
        List<ListPicker.Item> sports = new ArrayList<>();
        for (String id : Sport.IDS) {
            if ("all".equals(id)) continue;
            if (Sport.feedId(id) <= 0) continue;
            sports.add(new ListPicker.Item(Sport.label(id), "", id));
        }
        ListPicker.show(c, Lang.t("Choose sport"), sports, new ListPicker.Pick() {
            @Override public void pick(Object ref) {
                if (!(ref instanceof String)) return;
                final String id = (String) ref;
                int feedId = Sport.feedId(id);
                Toast.makeText(c, Lang.t("Loading matches…"), Toast.LENGTH_SHORT).show();
                FootballFeed.get(c).load(feedId, new FootballFeed.Callback() {
                    @Override public void done(FootballFeed.Feed feed) {
                        if (c instanceof android.app.Activity && ((android.app.Activity) c).isFinishing()) return;
                        if (feed == null || feed.matches.isEmpty()) {
                            Dialogs.info(c, Sport.label(id), feed == null ? Lang.t("Could not load matches. Check your internet connection.")
                                    : Lang.t("No matches found."));
                            return;
                        }
                        long now = System.currentTimeMillis();
                        boolean showWomen = App.get().store.showWomenMatches();
                        List<FootballFeed.Match> list = new ArrayList<>();
                        for (FootballFeed.Match m : feed.matches) {
                            if (!showWomen && m.women) continue;
                            if (m.end < now - 15 * 60000L) continue;
                            list.add(m);
                        }
                        if (list.isEmpty()) {
                            for (FootballFeed.Match m : feed.matches) {
                                if (!showWomen && m.women) continue;
                                list.add(m);
                            }
                        }
                        if (list.isEmpty()) {
                            Dialogs.info(c, Sport.label(id), Lang.t("No matches found."));
                            return;
                        }
                        Collections.sort(list, new Comparator<FootballFeed.Match>() {
                            @Override public int compare(FootballFeed.Match a,
                                                         FootballFeed.Match b) {
                                return Long.compare(a.start, b.start);
                            }
                        });
                        List<ListPicker.Item> items = new ArrayList<>();
                        for (FootballFeed.Match m : list) {
                            items.add(new ListPicker.Item(
                                    m.timeLabel + "  " + m.title, m.league, m));
                        }
                        ListPicker.show(c, Lang.t("Choose match"), items, new ListPicker.Pick() {
                            @Override public void pick(Object ref) {
                                if (!(ref instanceof FootballFeed.Match)) return;
                                FootballFeed.Match m = (FootballFeed.Match) ref;
                                App.get().store.setManualChannelFor(
                                        m, ch.id, ch.name, ch.url);
                                if (after != null) after.run();
                                Dialogs.info(c, Lang.t("Channel selected"),
                                        ch.name + Lang.t(" is now linked to:\n") + m.title
                                                + "\n" + m.timeLabel + "  ·  " + m.league);
                            }
                        });
                    }
                });
            }
        });
    }
}
