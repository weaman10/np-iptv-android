package com.npiptv.app.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/** Buttons side by side; those that do not fit go to the next line instead of being squeezed. */
final class FlowRow extends ViewGroup {
    private final int gap, lineGap;

    FlowRow(Context c, int gapDp) { super(c); gap = Ui.dp(c, gapDp); lineGap = Ui.dp(c, 8); }

    @Override protected void onMeasure(int w, int h) {
        measureChildren(w, h);
        int max = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(w);
        setMeasuredDimension(resolveSize(max, w), resolveSize(place(max, false), h));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) { place(r - l, true); }

    /** Where a title row's buttons go: in the row itself on a TV, in lines of their own width on a phone. */
    static ViewGroup beside(LinearLayout head) {
        if (Ui.isTelevision(head.getContext())) return head;
        FlowRow bar = new FlowRow(head.getContext(), 10);
        head.addView(bar, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        return bar;
    }

    /** @return the height of all lines. */
    private int place(int max, boolean set) {
        int x = 0, y = 0, line = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
            if (x > 0 && x + w > max) { x = 0; y += line + lineGap; line = 0; }
            if (set) v.layout(x, y, x + w, y + h);
            x += w + gap + ((MarginLayoutParams) v.getLayoutParams()).rightMargin;
            line = Math.max(line, h);
        }
        return y + line;
    }

    @Override protected boolean checkLayoutParams(LayoutParams p) { return p instanceof MarginLayoutParams; }
    @Override protected LayoutParams generateLayoutParams(LayoutParams p) { return new MarginLayoutParams(p); }
    @Override protected LayoutParams generateDefaultLayoutParams() {
        return new MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }
}
