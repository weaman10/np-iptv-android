package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** Full-screen-friendly scrollable picker (RecyclerView) for channels and matches. */
public final class ListPicker {
    public static final class Item {
        public final String title;
        public final String subtitle;
        public final Object ref;

        public Item(String title, String subtitle, Object ref) {
            this.title = title;
            this.subtitle = subtitle;
            this.ref = ref;
        }
    }

    public interface Pick { void pick(Object ref); }

    private ListPicker() {}

    public static void show(Context c, String title, final List<Item> items,
                            final Pick pick) {
        final Dialog d = new Dialog(c, android.R.style.Theme_Material_Dialog_NoActionBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window win = d.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(0.65f);
        }
        LinearLayout panel = Ui.col(c);
        panel.setBackground(Ui.panelBg(c));
        Ui.pad(panel, 20, 18, 20, 16);
        panel.addView(Ui.text(c, title, 20, Ui.TEXT, true));

        RecyclerView list = new RecyclerView(c);
        list.setLayoutManager(Ui.list(c));
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 4));
        final TextView close = Dialogs.button(c, Lang.t("Close"), false);
        final Adapter adapter = new Adapter(c, items, d, pick, close);
        list.setAdapter(adapter);
        panel.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        LinearLayout row = Ui.row(c, 8);
        row.setGravity(Gravity.END);
        row.addView(close);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(c, 8);
        panel.addView(row, rlp);

        d.setContentView(panel);
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            DisplayMetrics dm = c.getResources().getDisplayMetrics();
            int width = Math.min(dm.widthPixels - Ui.dp(c, 24), Ui.dp(c, 760));
            int height = Math.min(dm.heightPixels - Ui.dp(c, 40), Ui.dp(c, 660));
            w.setLayout(width, height);
        }
        if (!items.isEmpty()) {
            list.post(new Runnable() {
                @Override public void run() {
                    View first = list.getLayoutManager().findViewByPosition(0);
                    if (first != null) first.requestFocus();
                }
            });
        } else {
            close.requestFocus();
        }
    }

    private static class Adapter extends RecyclerView.Adapter<Adapter.H> {
        private final Context c;
        private final List<Item> items;
        private final Dialog dialog;
        private final Pick pick;
        private final TextView close;

        Adapter(Context c, List<Item> items, Dialog dialog, Pick pick, TextView close) {
            this.c = c;
            this.items = new ArrayList<>(items);
            this.dialog = dialog;
            this.pick = pick;
            this.close = close;
        }

        class H extends RecyclerView.ViewHolder {
            final LinearLayout box;
            final TextView title, sub;
            H(LinearLayout v) {
                super(v);
                box = v;
                title = (TextView) v.getChildAt(0);
                sub = (TextView) v.getChildAt(1);
            }
        }

        @Override public H onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout box = Ui.col(c);
            Ui.pad(box, 14, 9, 14, 9);
            box.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD_FOCUS, 8, Ui.LINE, 1));
            TextView title = Ui.text(c, "", 15, Ui.TEXT, true);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = Ui.text(c, "", 11, Ui.DIM, false);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            box.addView(title);
            box.addView(sub);
            Ui.focusable(box);
            Dialogs.jumpRight(box, close);
            return new H(box);
        }

        @Override public void onBindViewHolder(final H h, int position) {
            final Item item = items.get(position);
            h.title.setText(item.title);
            h.sub.setText(item.subtitle == null ? "" : item.subtitle);
            h.sub.setVisibility(item.subtitle == null || item.subtitle.isEmpty()
                    ? View.GONE : View.VISIBLE);
            h.box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                    if (pick != null) pick.pick(item.ref);
                }
            });
        }

        @Override public int getItemCount() { return items.size(); }
    }
}
