package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Store;
import com.npiptv.app.data.VodFilter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The SORTERA and LAND buttons shared by Filmer and Serier; both choices are stored per account. */
final class VodChips {
    private static final String[] SORT_NAMES = {Lang.t("DEFAULT"), Lang.t("RATING"), Lang.t("NEWEST")};

    private final Context c;
    private final String kind;
    final TextView sortBtn, regionBtn;
    /** The groups the section would show without the country filter: only their countries are offered. */
    private List<Models.Category> groups = new ArrayList<>();
    private Set<String> regions = new LinkedHashSet<>();

    /** {@code changed} reapplies the group list and reloads the posters. */
    VodChips(Context c, final String kind, TextView sortBtn, TextView regionBtn, final Runnable changed) {
        this.c = c;
        this.kind = kind;
        this.sortBtn = sortBtn;
        this.regionBtn = regionBtn;
        sortBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                store().setVodSort(kind, (sort() + 1) % SORT_NAMES.length);
                changed.run();
            }
        });
        regionBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { chooseRegions(changed); }
        });
    }

    /** UP/DOWN between the title row and the search row; by geometry UP from SÖK ends up in the folders. */
    void link(View groups, View search, View input, View searchGroups) {
        for (View v : new View[]{sortBtn, regionBtn, groups, search, input, searchGroups}) v.setId(View.generateViewId());
        search.setNextFocusUpId(sortBtn.getId());
        input.setNextFocusUpId(sortBtn.getId());
        searchGroups.setNextFocusUpId(groups.getId());
        sortBtn.setNextFocusDownId(input.getId());
        regionBtn.setNextFocusDownId(input.getId());
        groups.setNextFocusDownId(searchGroups.getId());
    }

    private static Store store() { return App.get().store; }

    int sort() { return store().vodSort(kind); }

    /** Keeps the groups of the picked countries. */
    List<Models.Category> filter(List<Models.Category> visible) {
        groups = new ArrayList<>(visible);
        regions = VodFilter.active(store().pickedGroups(kind + "_region"), groups);
        List<Models.Category> out = new ArrayList<>();
        for (Models.Category cat : visible) if (cat.id.isEmpty() || matches(cat.name)) out.add(cat);
        int s = sort();
        style(sortBtn, Lang.t("SORT · ") + SORT_NAMES[s], s != VodFilter.DEFAULT);
        style(regionBtn, Lang.t("COUNTRY · ") + (regions.isEmpty() ? Lang.t("ALL") : regions.size() > 3 ? regions.size() + Lang.t(" SELECTED") : android.text.TextUtils.join(" ", regions)
                .toUpperCase(java.util.Locale.ROOT).replace("OTHER", Lang.t("OTHERS")).replace("NORDIC", Lang.t("NORDIC"))), !regions.isEmpty());
        return out;
    }

    boolean active() { return !regions.isEmpty(); }

    boolean matches(String groupName) { return VodFilter.matches(regions, groupName); }

    private void style(TextView t, String label, boolean on) {
        t.setText(label);
        t.setTextColor(on ? Ui.TEXT : Ui.DIM);
        t.setBackground(Ui.ringBg(c, on ? Ui.alpha(Ui.accent(c), 0x33) : Ui.CARD, Ui.CARD_FOCUS, 9,
                on ? Ui.accent(c) : Ui.LINE));
    }

    private void chooseRegions(final Runnable changed) {
        final List<String[]> options = VodFilter.options(groups);
        if (options.isEmpty()) {
            android.widget.Toast.makeText(c, Lang.t("The group names say nothing about countries."), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[options.size()];
        boolean[] checked = new boolean[options.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = options.get(i)[1];
            checked[i] = regions.contains(options.get(i)[0]);
        }
        final Set<String> working = new LinkedHashSet<>(regions);
        Dialogs.checkList(c, Lang.t("Country"), Lang.t("The list, sorting and search only cover the countries you select."),
                Lang.t("All countries"), labels, checked, new Dialogs.CheckList() {
                    @Override public void toggled(int index, boolean on) {
                        String code = options.get(index)[0];
                        if (on) working.add(code); else working.remove(code);
                    }
                    @Override public void cleared() { working.clear(); }
                    @Override public void closed() {
                        store().setPickedGroups(kind + "_region", working);
                        changed.run();
                        regionBtn.requestFocus();
                    }
                });
    }
}
