package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;

import com.npiptv.app.App;
import com.npiptv.app.data.MatchResolver;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Store;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Manual group (category) picker for Live-TV, movies and series. An empty
 * selection means "all groups", so a pick always narrows the work the TV does:
 * fewer channels to read, fewer movies to page through.
 */
public final class GroupPicker {
    private GroupPicker() {}

    public static void show(final Context c, final String kind, String title,
                            List<Models.Category> cats, final Runnable after) {
        if (cats == null) return;
        final Store store = Store.get(App.get());
        open(c, title, cats, store.pickedGroups(kind), new Sink() {
            @Override public void save(Set<String> ids) { store.setPickedGroups(kind, ids); }
            @Override public void closed(Set<String> ids) {
                store.setPickedGroups(kind, ids);
                if (after != null) after.run();
            }
        });
    }

    /** Result of a picker that is kept in memory only (e.g. the search group filter). */
    public interface Picked { void done(Set<String> ids); }

    /**
     * Same check list, but the selection is not stored: the caller gets a
     * copy when the dialog closes. Used by the search in Filmer/Serier so the
     * search filter never changes the groups of the normal list.
     */
    public static void showLocal(Context c, String title, List<Models.Category> cats,
                                 Set<String> current, final Picked after) {
        if (cats == null) return;
        open(c, title, cats, current == null ? new LinkedHashSet<String>() : current, new Sink() {
            @Override public void save(Set<String> ids) {}
            @Override public void closed(Set<String> ids) {
                if (after != null) after.done(new LinkedHashSet<>(ids));
            }
        });
    }

    private interface Sink {
        void save(Set<String> ids);
        void closed(Set<String> ids);
    }

    private static void open(final Context c, String title, List<Models.Category> cats,
                             Set<String> picked, final Sink sink) {
        final List<Models.Category> sorted = new ArrayList<>();
        for (Models.Category cat : cats) {
            if (cat == null || cat.id == null || cat.id.isEmpty()) continue;
            sorted.add(cat);
        }
        Collections.sort(sorted, MatchResolver.SWEDISH_FIRST);
        String[] labels = new String[sorted.size()];
        boolean[] checked = new boolean[sorted.size()];
        for (int i = 0; i < sorted.size(); i++) {
            labels[i] = sorted.get(i).name;
            checked[i] = picked.contains(sorted.get(i).id);
        }
        final Set<String> working = new LinkedHashSet<>(picked);
        Dialogs.checkList(c, title,
                Lang.t("Select the groups you want to see. \"All groups\" (at the top) is on ")
                        + Lang.t("as long as nothing is selected."),
                Lang.t("All groups"), labels, checked, new Dialogs.CheckList() {
                    @Override public void toggled(int index, boolean on) {
                        if (index < 0 || index >= sorted.size()) return;
                        String id = sorted.get(index).id;
                        if (on) working.add(id); else working.remove(id);
                        sink.save(working);
                    }

                    @Override public void cleared() {
                        working.clear();
                        sink.save(working);
                    }

                    @Override public void closed() {
                        sink.closed(working);
                    }
                });
    }

    /** "3 grupper" or empty when everything is shown. */
    public static String summary(String kind) {
        int n = Store.get(App.get()).pickedGroups(kind).size();
        return n == 0 ? "" : n + (n == 1 ? Lang.t(" group") : Lang.n(n, " groups"));
    }

    /** Small state for the section's filter button. */
    public static boolean active(String kind) {
        return !Store.get(App.get()).pickedGroups(kind).isEmpty();
    }
}
