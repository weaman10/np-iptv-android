package com.npiptv.app.data;

import java.util.ArrayList;
import java.util.List;

/** Moving a channel: the rows between its old and new place change row numbers with each other. */
final class RowMove {
    /** A row number no stored row has. */
    static final long PARK = -1;

    private RowMove() {}

    /**
     * {from, to} row numbers in an order where the target is always free. rows = ascending, with the moved
     * row at one end and the row it is placed next to at the other; down = the moved row is the first one.
     */
    static List<long[]> steps(List<Long> rows, boolean down, boolean after) {
        List<Long> r = new ArrayList<>(rows);
        if (down && !after) r.remove(r.size() - 1);
        if (!down && after) r.remove(0);
        List<long[]> out = new ArrayList<>();
        int n = r.size();
        if (n < 2) return out;
        if (!down) java.util.Collections.reverse(r);
        out.add(new long[]{r.get(0), PARK});
        for (int i = 1; i < n; i++) out.add(new long[]{r.get(i), r.get(i - 1)});
        out.add(new long[]{PARK, r.get(n - 1)});
        return out;
    }
}
