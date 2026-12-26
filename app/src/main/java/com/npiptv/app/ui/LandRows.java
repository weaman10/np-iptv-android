package com.npiptv.app.ui;

import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.npiptv.app.data.Models;
import com.npiptv.app.data.VodFilter;

import java.util.ArrayList;
import java.util.List;

/**
 * The group rows in Movies and Series: groups without a country ("TOP MOVIES", "NETFLIX") first, as the
 * provider sorted them, then the countries as folded rows with the groups of the open one below it.
 */
final class LandRows {
    final List<Models.Category> rows = new ArrayList<>();
    private List<Models.Category> groups = new ArrayList<>();
    private List<VodFilter.Folder> lands = new ArrayList<>();
    /** Id of the country that is folded out, "" = none. */
    private String open = "";
    private final View root;
    private final RecyclerView list;

    LandRows(View root, RecyclerView list) { this.root = root; this.list = list; }

    void set(List<Models.Category> all) {
        groups = new ArrayList<>(all);
        lands = VodFilter.vodFolders(groups);
        build();
    }

    private void build() {
        rows.clear();
        for (Models.Category cat : groups) if (landOf(cat.id).isEmpty()) rows.add(cat);
        for (VodFilter.Folder f : lands) {
            rows.add(new Models.Category(f.id, f.name));
            if (f.id.equals(open)) rows.addAll(f.cats);
        }
    }

    VodFilter.Folder at(int pos) {
        if (pos >= 0 && pos < rows.size()) for (VodFilter.Folder f : lands) if (f.id.equals(rows.get(pos).id)) return f;
        return null;
    }

    /** The country a group is folded into, "" when it lies on its own. */
    String landOf(String id) {
        for (VodFilter.Folder f : lands) for (Models.Category cat : f.cats) if (cat.id.equals(id)) return f.id;
        return "";
    }

    boolean isOpen(VodFilter.Folder f) { return f.id.equals(open); }

    /** Row of the open group, of its country when that is folded, else the first. */
    int selected(String catId) {
        int i = rowOf(catId);
        if (i < 0) i = rowOf(landOf(catId));
        return i >= 0 ? i : rows.isEmpty() ? -1 : 0;
    }

    private int rowOf(String id) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).id.equals(id)) return i;
        return -1;
    }

    /** See {@link FolderNav.Host#fold}. */
    boolean fold(int pos, boolean openOnly) {
        VodFilter.Folder land = at(pos);
        if (land == null) return false;
        if (isOpen(land) && openOnly) ListPager.focusRow(list, pos + 1);
        else show(isOpen(land) ? "" : land.id, land.id);
        return true;
    }

    /** See {@link FolderNav.Host#foldUp}. */
    boolean foldUp(int pos) {
        if (pos < 0 || open.isEmpty() || !landOf(rows.get(pos).id).equals(open)) return false;
        show("", open);
        return true;
    }

    private void show(String land, String focus) {
        open = land;
        build();
        int pos = Math.max(0, rowOf(focus));
        Ui.redrawList(root, list, list.getAdapter(), pos);
        ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(Math.max(0, pos - 1), 0);
    }
}
