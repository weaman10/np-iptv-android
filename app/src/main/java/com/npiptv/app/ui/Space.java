package com.npiptv.app.ui;

import android.graphics.Rect;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

/** Simple gap decoration for RecyclerViews. */
public class Space extends RecyclerView.ItemDecoration {
    private final int h, v;

    public Space(int horizontalDp, int verticalDp) {
        this.h = horizontalDp;
        this.v = verticalDp;
    }

    @Override public void getItemOffsets(Rect out, View view, RecyclerView parent, RecyclerView.State state) {
        out.left = Ui.dp(view.getContext(), h / 2f);
        out.right = Ui.dp(view.getContext(), h / 2f);
        out.top = Ui.dp(view.getContext(), v / 2f);
        out.bottom = Ui.dp(view.getContext(), v / 2f);
    }
}
