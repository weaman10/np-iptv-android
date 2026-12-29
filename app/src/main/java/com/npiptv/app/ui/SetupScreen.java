package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.data.HealthTest;
import com.npiptv.app.R;
import com.npiptv.app.data.Models;
import com.npiptv.app.data.Source;
import com.npiptv.app.data.Util;

import java.util.HashMap;
import java.util.List;

/** First-run setup: Xtream Codes or M3U. */
public class SetupScreen {
    public interface Listener { void onReady(); }

    private final Context c;
    private final Listener listener;
    private final LinearLayout form;
    private final TextView status;
    private final View root;

    private boolean xtream = true;
    private EditText server, user, pass, m3u, epg, name;
    private LinearLayout openAnyway;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HashMap<EditText, LinearLayout> wraps = new HashMap<>();

    public SetupScreen(Context c, Listener l) {
        this.c = c;
        this.listener = l;

        FrameLayout frame = new FrameLayout(c);
        frame.setBackgroundColor(Ui.BG);

        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        frame.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout outer = Ui.col(c);
        outer.setGravity(Gravity.CENTER_HORIZONTAL);
        Ui.pad(outer, 48, 28, 48, 40);
        scroll.addView(outer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout brand = Ui.row(c, 14);
        brand.addView(Ui.icon(c, R.drawable.ic_logo, 34, Ui.accent(c)));
        brand.addView(Ui.text(c, "NP IPTV", 42, Ui.TEXT, true));
        outer.addView(brand);

        TextView sub = Ui.text(c, Lang.t("Live TV, movies, series and a sports guide from your own provider."),
                16, Ui.DIM, false);
        sub.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 22));
        outer.addView(sub);

        LinearLayout card = Ui.col(c);
        card.setBackground(Ui.shape(Ui.BG_SOFT, 18, c, Ui.LINE, 1));
        Ui.pad(card, 30, 24, 30, 24);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                Ui.dp(c, Math.min(760, Math.max(320, Ui.widthDp(c) - 72))),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        outer.addView(card, cardLp);

        LinearLayout tabs = Ui.row(c, 10);
        final TextView tabXtream = tab("Xtream Codes");
        final TextView tabM3u = tab("M3U / M3U8");
        tabs.addView(tabXtream);
        tabs.addView(tabM3u);
        card.addView(tabs);

        tabXtream.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { xtream = true; tabXtream.setSelected(true); tabM3u.setSelected(false); rebuild(); }
        });
        tabM3u.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { xtream = false; tabM3u.setSelected(true); tabXtream.setSelected(false); rebuild(); }
        });
        tabXtream.setSelected(true);

        name = field(Lang.t("Name (optional)"), Lang.t("My provider"), InputType.TYPE_CLASS_TEXT);
        server = field(Lang.t("Server address"), "http://server:8080", URL);
        user = field(Lang.t("Username"), "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pass = field(Lang.t("Password"), "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        m3u = field(Lang.t("M3U link"), "https://.../playlist.m3u", URL);
        epg = field(Lang.t("Guide link, EPG (optional)"), "https://.../xmltv.xml", URL);

        form = Ui.col(c);
        card.addView(form);

        status = Ui.text(c, "", 14, Ui.DIM, false);
        status.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 8));
        card.addView(status);

        Button connect = new Button(c);
        connect.setText(Lang.t("Connect"));
        connect.setTextSize(17);
        connect.setAllCaps(false);
        connect.setBackground(Ui.stateBg(c, Ui.accent(c), Ui.accent(c), 10, 0, 0));
        connect.setTextColor(0xFF06121F);
        Ui.focusScale(connect);
        connect.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { connect(); }
        });
        card.addView(connect, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 52)));

        // Remote-friendly escape hatch when the provider is slow or the TV is offline.
        openAnyway = Ui.col(c);
        TextView skip = Ui.text(c, Lang.t("Open without testing the login"), 13, Ui.DIM, true);
        skip.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 4));
        skip.setGravity(Gravity.CENTER);
        skip.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
        Ui.focusable(skip);
        skip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { connect(false); }
        });
        openAnyway.addView(skip);
        openAnyway.setVisibility(View.GONE);
        card.addView(openAnyway);

        TextView restore = Ui.text(c, Lang.t("Restore from a backup"), 13, Ui.accent(c), true);
        Ui.pad(restore, 0, 12, 0, 8);
        restore.setGravity(Gravity.CENTER);
        restore.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
        Ui.focusable(restore);
        restore.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                BackupDialog.open(c, new Runnable() {
                    @Override public void run() { listener.onReady(); }
                });
            }
        });
        card.addView(restore);

        final TextView proxy = Ui.text(c, proxyLabel(), 13, Ui.accent(c), true);
        Ui.pad(proxy, 0, 12, 0, 8);
        proxy.setGravity(Gravity.CENTER);
        proxy.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
        Ui.focusable(proxy);
        proxy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ProxyEditor.open(c, new Runnable() {
                    @Override public void run() { proxy.setText(proxyLabel()); }
                });
            }
        });
        card.addView(proxy);

        List<Models.Profile> saved = App.get().store.profiles();
        if (!saved.isEmpty()) {
            TextView head = Ui.text(c, Lang.t("Saved accounts"), 13, Ui.DIM, true);
            head.setPadding(0, Ui.dp(c, 26), 0, Ui.dp(c, 8));
            outer.addView(head);
            for (int i = 0; i < saved.size(); i++) addSaved(outer, saved.get(i));
        }

        root = frame;
        rebuild();
        // A TV remote must always land on a field; without this nothing has focus.
        frame.post(new Runnable() {
            @Override public void run() {
                EditText first = name;
                if (first != null) first.requestFocus();
            }
        });
    }

    public View view() { return root; }

    /** The class is needed too: without it keyboards drop letters or do not open. */
    static final int URL = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI;
    private final java.util.List<View> savedRows = new java.util.ArrayList<>();
    private boolean connecting;

    private void addSaved(LinearLayout outer, Models.Profile p) {
        final LinearLayout row = Ui.row(c, 12);
        savedRows.add(row);   // same order as the stored profiles
        row.setBackground(Ui.shape(Ui.BG_SOFT, 12, c, Ui.LINE, 1));
        Ui.pad(row, 16, 10, 16, 10);
        final TextView label = Ui.text(c, p.name.isEmpty() ? p.server : p.name, 15, Ui.TEXT, true);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Ui.text(c, p.isXtream() ? "XTREAM" : "M3U", 11, Ui.accent(c), true));

        TextView use = Ui.text(c, Lang.t("Connect"), 14, Ui.accent(c), true);
        use.setPadding(Ui.dp(c, 14), Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 4));
        use.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
        Ui.focusable(use);
        use.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                HealthTest.get(c).stop();
                App.get().store.setActiveIndex(savedRows.indexOf(row));
                listener.onReady();
            }
        });
        row.addView(use);

        TextView del = Ui.text(c, Lang.t("Remove"), 14, Ui.DANGER, true);
        del.setPadding(Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 4));
        del.setBackground(Ui.stateBg(c, 0x00000000, Ui.CARD_FOCUS, 8, 0, 0));
        Ui.focusable(del);
        del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Dialogs.confirm(c, Lang.t("Remove the account?"), Lang.t("The login and the lists for ") + label.getText()
                        + Lang.t(" will be removed."), new Runnable() {
                    @Override public void run() {
                        HealthTest.get(c).stop();
                        App.get().store.removeProfile(savedRows.indexOf(row));
                        App.get().source = null;   // may have been this one
                        savedRows.remove(row);
                        linearParent(row).removeView(row);
                        name.requestFocus();
                    }
                });
            }
        });
        row.addView(del);

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                Ui.dp(c, Math.min(760, Math.max(320, Ui.widthDp(c) - 72))),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(c, 8);
        outer.addView(row, rlp);
    }

    private static String proxyLabel() {
        return App.get().store.proxy().on() ? "Proxy: " + ProxyEditor.summary() : Lang.t("Use your own proxy (optional)");
    }

    private static LinearLayout linearParent(View v) {
        return (LinearLayout) v.getParent();
    }

    private TextView tab(String label) {
        TextView t = Ui.text(c, label, 15, Ui.DIM, true);
        t.setPadding(Ui.dp(c, 18), Ui.dp(c, 9), Ui.dp(c, 18), Ui.dp(c, 9));
        t.setBackground(Ui.stateBg(c, Ui.CARD, Ui.CARD_FOCUS, 9, Ui.LINE, 1));
        Ui.focusable(t);
        return t;
    }

    private EditText field(String label, String hint, int type) {
        LinearLayout wrap = new LinearLayout(c);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 2));
        wrap.addView(Ui.text(c, label, 12, Ui.DIM, true));

        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(Ui.DIM);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setImeOptions(Ui.IME_FIELD);
        e.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 9, Ui.LINE, 1));
        e.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        wrap.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)));
        wraps.put(e, wrap);
        return e;
    }

    private void rebuild() {
        form.removeAllViews();
        if (xtream) {
            form.addView(wraps.get(name));
            form.addView(wraps.get(server));
            form.addView(wraps.get(user));
            form.addView(wraps.get(pass));
            form.addView(wraps.get(epg));
        } else {
            form.addView(wraps.get(name));
            form.addView(wraps.get(m3u));
            form.addView(wraps.get(epg));
        }
        status.setText("");
    }

    private void connect() { connect(true); }

    /** @param check false saves the profile and opens the app without waiting for the provider. */
    private void connect(final boolean check) {
        final String n = name.getText().toString().trim();
        final String srv = server.getText().toString().trim();
        final String u = user.getText().toString().trim();
        final String pw = pass.getText().toString();
        final String m3uUrl = Util.webAddress(m3u.getText().toString());
        final String epgUrl = Util.webAddress(epg.getText().toString());
        if (epgUrl.isEmpty() && !epg.getText().toString().trim().isEmpty()) {
            status.setText(Lang.t("The guide link is not correct. It must start with http:// or https://. Fix it or leave the field empty."));
            return;
        }

        final Models.Profile p = new Models.Profile();
        p.name = n;
        p.epgUrl = epgUrl;
        if (xtream) {
            if (srv.isEmpty() || u.isEmpty()) { status.setText(Lang.t("Server and username are required.")); return; }
            if (Util.webAddress(srv).isEmpty()) { status.setText(Lang.t("The server address is not valid. Write for example http://server.com:8080")); return; }
            p.kind = "xtream";
            p.server = srv;
            p.user = u;
            p.pass = pw;
        } else {
            if (m3uUrl.isEmpty()) { status.setText(Lang.t("Enter a valid M3U link, for example http://server.com/list.m3u")); return; }
            p.kind = "m3u";
            p.m3uUrl = m3uUrl;
            p.server = m3uUrl;
        }
        if (p.name.isEmpty()) p.name = xtream ? srv : Lang.t("My playlist");

        if (!check) {
            HealthTest.get(c).stop();
            App.get().store.addProfile(p);
            status.setTextColor(Ui.OK);
            status.setText(Lang.t("Saved – loading in the app…"));
            listener.onReady();
            return;
        }

        status.setTextColor(Ui.DIM);
        if (connecting) return;   // a second press must not save the source twice
        status.setText(Lang.t("Connecting…"));
        openAnyway.setVisibility(View.GONE);
        // A big M3U playlist can take minutes to parse on the TV, so it is loaded inside
        // the app (Live-TV shows progress and errors). Xtream is checked here, quickly.
        if (!xtream) {
            HealthTest.get(c).stop();
            App.get().store.addProfile(p);
            status.setTextColor(Ui.OK);
            status.setText(Lang.t("Saved – the playlist is loading in the app…"));
            listener.onReady();
            return;
        }
        handler.postDelayed(new Runnable() {
            @Override public void run() { openAnyway.setVisibility(View.VISIBLE); }
        }, 12000);
        connecting = true;
        final Source src = App.createSource(p);
        App.get().bg(new App.Job<Integer>() {
            @Override public Integer run() throws Exception { return src.liveCategories().size(); }
        }, new App.Done<Integer>() {
            @Override public void done(Integer value, Exception e) {
                connecting = false;
                if (root.getParent() == null) return;   // left meanwhile, perhaps with another source
                openAnyway.setVisibility(View.VISIBLE);
                if (e != null) {
                    status.setTextColor(Ui.DANGER);
                    status.setText(Lang.t("Could not connect: ") + Util.netError(e)
                            + Lang.t("\nCheck the address and that the TV is online. You can open anyway."));
                    return;
                }
                HealthTest.get(c).stop();
                App.get().store.addProfile(p);
                status.setTextColor(Ui.OK);
                status.setText(Lang.t("Connected – ") + (value == null ? 0 : value) + Lang.n((value == null ? 0 : value), " groups."));
                listener.onReady();
            }
        });
    }
}
