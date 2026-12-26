package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;

import java.util.ArrayList;
import java.util.List;

/** Shared playback helpers used by several screens. */
public final class Openers {
    private Openers() {}

    public static void playChannel(Context c, Models.Channel ch) {
        playChannel(c, ch, "");
    }

    /** @param origin screen that started playback ("favorites" makes BACK return there). */
    public static void playChannel(Context c, Models.Channel ch, String origin) {
        if (App.get().source == null) return;
        Players.Item it = item(ch);
        it.origin = origin == null ? "" : origin;
        try {
            App.get().store.addRecent(ch);
            App.get().store.setLastChannel(ch.id);
        } catch (Exception ignored) {}
        Players.open(c, it);
    }

    static Players.Item item(Models.Channel ch) {
        Source s = App.get().source;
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
        return it;
    }

    public static void playMovie(Context c, Models.Movie m) {
        Source s = App.get().source;
        if (s == null) return;
        Players.Item it = new Players.Item();
        it.url = s.movieUrl(m);
        it.title = m.name;
        it.subtitle = "";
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
    }

    public interface Status { void set(String text); }

    public static void playSeries(final Context c, final Models.Series s, final Status status) {
        final Source src = App.get().source;
        if (src == null) return;
        if (status != null) status.set(Lang.t("Loading episodes…"));
        App.get().bg(new App.Job<List<Models.Season>>() {
            @Override public List<Models.Season> run() throws Exception { return src.seasons(s.id); }
        }, new App.Done<List<Models.Season>>() {
            @Override public void done(List<Models.Season> value, Exception e) {
                if (status != null) status.set("");
                if (e != null) {
                    Dialogs.info(c, s.name, Lang.t("Could not load the episodes. ") + com.npiptv.app.data.Util.netError(e));
                    return;
                }
                if (value == null || value.isEmpty()) {
                    Dialogs.info(c, s.name, Lang.t("No episodes found."));
                    return;
                }
                final List<Models.Season> seasons = new ArrayList<>();
                for (Models.Season sn : value) if (!sn.episodes.isEmpty()) seasons.add(sn);
                if (seasons.isEmpty()) {
                    Dialogs.info(c, s.name, Lang.t("No episodes found."));
                    return;
                }
                if (seasons.size() == 1) { chooseEpisode(c, src, s, seasons, 0); return; }
                String[] names = new String[seasons.size()];
                for (int i = 0; i < names.length; i++) {
                    names[i] = Lang.t("Season ") + seasons.get(i).number + "  ·  "
                            + seasons.get(i).episodes.size() + Lang.t(" episodes");
                }
                Dialogs.choose(c, s.name, names, new Dialogs.Pick() {
                    @Override public void pick(int index, String v) {
                        if (index >= 0 && index < seasons.size()) chooseEpisode(c, src, s, seasons, index);
                    }
                });
            }
        });
    }

    private static void chooseEpisode(final Context c, final Source src, final Models.Series s,
                                      List<Models.Season> seasons, int at) {
        final List<Models.Episode> flat = new ArrayList<>(seasons.get(at).episodes);
        final int shown = flat.size();
        final String[] labels = new String[shown];
        for (int i = 0; i < shown; i++) {
            Models.Episode ep = flat.get(i);
            labels[i] = "S" + ep.season + " E" + ep.episode
                    + (ep.title == null || ep.title.isEmpty() ? "" : "  ·  " + ep.title);
        }
        Dialogs.choose(c, s.name, labels, new Dialogs.Pick() {
            @Override public void pick(int index, String v) {
                if (index < 0 || index >= flat.size()) return;
                Models.Episode ep = flat.get(index);
                Players.Item it = new Players.Item();
                it.url = src.episodeUrl(ep);
                it.title = s.name;
                it.subtitle = "S" + ep.season + " E" + ep.episode;
                it.logo = s.poster;
                it.key = "series:" + ep.id;
                it.type = "series";
                it.id = ep.id;
                it.seriesId = s.id;
                it.ext = ep.ext;
                try {
                    Models.Progress p = App.get().store.progress(it.key);
                    if (p != null && App.get().store.resumeEnabled()) it.startAt = p.position;
                } catch (Exception ignored) {}
                Players.open(c, it);
            }
        });
    }
}
