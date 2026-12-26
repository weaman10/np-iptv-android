package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Activity;
import android.content.Context;

import com.npiptv.app.App;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Catch-up: programmes the provider has recorded the last days. */
final class Archive {
    private Archive() {}

    interface Open { void open(Players.Item it); }

    /** Plays p from its start. */
    static void play(final Context c, final Models.Channel ch, final Models.Program p) {
        play(c, ch, p, new Open() { @Override public void open(Players.Item it) { Players.open(c, it); } });
    }

    private static void play(final Context c, final Models.Channel ch, final Models.Program p, final Open open) {
        final Source s = App.get().source;
        if (s == null) return;
        App.get().bg(new App.Job<Players.Item>() {
            @Override public Players.Item run() throws Exception {
                int minutes = (int) Math.max(1, (p.end - p.start + 59_999) / 60000L);
                Players.Item it = new Players.Item();
                it.url = s.archiveUrl(ch.id, p.start, minutes);
                it.altUrl = s.archiveUrlAlt(ch.id, p.start, minutes);
                it.title = p.title;
                it.subtitle = ch.name + "  ·  " + day(p.start) + " " + Util.hm(p.start);
                it.logo = ch.logo;
                it.key = "catchup:" + ch.id + ":" + p.start;
                it.type = "catchup";
                it.id = ch.id;
                it.ext = "ts";
                return it;
            }
        }, new App.Done<Players.Item>() {
            @Override public void done(Players.Item it, Exception e) {
                if (gone(c)) return;
                if (e != null || it.url.isEmpty()) Dialogs.info(c, Lang.t("Earlier programmes"), Lang.t("Could not load the programme."));
                else open.open(it);
            }
        });
    }

    /** Days, then the programmes of the day. */
    static void list(final Context c, final Models.Channel ch) {
        load(c, ch, new Loaded() {
            @Override public void done(List<Models.Program> all) {
                final Map<String, List<Models.Program>> days = new LinkedHashMap<>();
                for (int i = all.size() - 1; i >= 0; i--) {
                    String d = day(all.get(i).start);
                    if (!days.containsKey(d)) days.put(d, new ArrayList<Models.Program>());
                    days.get(d).add(all.get(i));
                }
                final String[] names = days.keySet().toArray(new String[0]);
                if (names.length == 1) { pick(c, ch, names[0], days.get(names[0])); return; }
                Dialogs.choose(c, Lang.t("Earlier programmes  ·  ") + ch.name, names, new Dialogs.Pick() {
                    @Override public void pick(int index, String value) { Archive.pick(c, ch, value, days.get(value)); }
                });
            }
        });
    }

    private static void pick(final Context c, final Models.Channel ch, String day, final List<Models.Program> list) {
        String[] rows = new String[list.size()];
        for (int i = 0; i < rows.length; i++) rows[i] = Util.hm(list.get(i).start) + "   " + list.get(i).title;
        Dialogs.choose(c, day + "  ·  " + ch.name, rows, new Dialogs.Pick() {
            @Override public void pick(int index, String value) { play(c, ch, list.get(index)); }
        });
    }

    /** The programme that is on now, from its start. */
    static void fromStart(final Context c, final Models.Channel ch, final Open open) {
        load(c, ch, new Loaded() {
            @Override public void done(List<Models.Program> all) {
                Models.Program p = all.get(all.size() - 1);
                if (!p.isNow(System.currentTimeMillis())) Dialogs.info(c, Lang.t("From the start"), Lang.t("The programme cannot be played from the start."));
                else play(c, ch, p, open);
            }
        });
    }

    private interface Loaded { void done(List<Models.Program> all); }

    private static void load(final Context c, final Models.Channel ch, final Loaded then) {
        final Source s = App.get().source;
        if (s == null) return;
        App.get().bg(new App.Job<List<Models.Program>>() {
            @Override public List<Models.Program> run() throws Exception { return s.archive(ch.id); }
        }, new App.Done<List<Models.Program>>() {
            @Override public void done(List<Models.Program> all, Exception e) {
                if (gone(c)) return;
                if (e != null || all.isEmpty()) {
                    Dialogs.info(c, Lang.t("Earlier programmes"), e != null ? Lang.t("The provider does not answer.")
                            : Lang.t("The provider has nothing recorded from this channel."));
                } else then.done(all);
            }
        });
    }

    private static boolean gone(Context c) { return c instanceof Activity && ((Activity) c).isFinishing(); }

    private static String day(long t) {
        String d = new SimpleDateFormat("EEEE d MMMM", Lang.locale()).format(new Date(t));
        return d.substring(0, 1).toUpperCase(Lang.locale()) + d.substring(1);
    }
}
