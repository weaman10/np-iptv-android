package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.npiptv.app.data.Models;

/** Edit the active source in place: name, host, credentials, playlist/EPG links. */
public final class SourceEditor {
    public interface Done { void done(Models.Profile edited); }

    private SourceEditor() {}

    public static void edit(Context c, final Models.Profile p, final Done done) {
        if (p == null) return;
        final Dialog d = new Dialog(c, android.R.style.Theme_Material_Dialog_NoActionBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window win = d.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(0.7f);
        }

        LinearLayout panel = Ui.col(c);
        panel.setBackground(Ui.panelBg(c));
        Ui.pad(panel, 20, 16, 20, 14);

        panel.addView(Ui.text(c, Lang.t("Edit account"), 20, Ui.TEXT, true));
        panel.addView(Ui.text(c, p.isXtream() ? "Xtream Codes" : "M3U / M3U8",
                11, Ui.accent(c), true));

        ScrollView scroll = new ScrollView(c);
        LinearLayout form = Ui.col(c);
        Ui.pad(form, 0, 10, 0, 6);
        scroll.addView(form, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText name = field(c, form, Lang.t("Name"), p.name);
        final EditText server = p.isXtream() ? field(c, form, Lang.t("Server address"), p.server) : null;
        final EditText user = p.isXtream() ? field(c, form, Lang.t("Username"), p.user) : null;
        final EditText pass = p.isXtream()
                ? field(c, form, Lang.t("Password"), p.pass) : null;
        if (pass != null) pass.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final EditText m3u = p.isXtream() ? null : field(c, form, Lang.t("M3U link"), p.m3uUrl);
        final EditText epg = field(c, form, Lang.t("Guide link, EPG (optional)"), p.epgUrl);

        for (EditText e : new EditText[]{server, m3u, epg}) if (e != null) e.setInputType(SetupScreen.URL);
        if (user != null) user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);

        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout buttons = Ui.row(c, 10);
        buttons.setGravity(Gravity.END);
        TextView cancel = Dialogs.button(c, Lang.t("Cancel"), false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        TextView save = Dialogs.button(c, Lang.t("Save"), true);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Models.Profile out = new Models.Profile();
                out.kind = p.kind;
                out.name = name.getText().toString().trim();
                String typed = epg.getText().toString().trim();
                out.epgUrl = com.npiptv.app.data.Util.webAddress(typed);
                if (out.epgUrl.isEmpty() && !typed.isEmpty()) { Dialogs.info(c, Lang.t("Not saved"), Lang.t("The guide link is not correct.")); return; }
                if (p.isXtream()) {
                    out.server = server.getText().toString().trim();
                    out.user = user.getText().toString().trim();
                    out.pass = pass.getText().toString();
                    if (com.npiptv.app.data.Util.webAddress(out.server).isEmpty() || out.user.isEmpty()) {
                        Dialogs.info(c, Lang.t("Not saved"), Lang.t("Enter the server address and the username."));
                        return;
                    }
                    if (out.name.isEmpty()) out.name = out.server;
                } else {
                    out.m3uUrl = com.npiptv.app.data.Util.webAddress(m3u.getText().toString());
                    out.server = out.m3uUrl;
                    if (out.m3uUrl.isEmpty()) { Dialogs.info(c, Lang.t("Not saved"), Lang.t("The M3U link is not correct.")); return; }
                    if (out.name.isEmpty()) out.name = Lang.t("My playlist");
                }
                d.dismiss();
                if (done != null) done.done(out);
            }
        });
        buttons.addView(cancel);
        buttons.addView(save);
        panel.addView(buttons, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Remote: RIGHT on a field jumps to Spara.
        View[] fields = new View[]{server, user, pass, m3u, epg};
        for (View f : fields) if (f != null) Dialogs.jumpRight(f, save);
        Dialogs.jumpRight(name, save);

        d.setContentView(panel);
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
            int width = Math.min(dm.widthPixels - Ui.dp(c, 24), Ui.dp(c, 700));
            int height = Math.min(dm.heightPixels - Ui.dp(c, 32), Ui.dp(c, 640));
            w.setLayout(width, height);
        }
        Dialogs.focus(name);
    }

    static EditText field(Context c, LinearLayout form, String label, String value) {
        LinearLayout wrap = Ui.col(c);
        Ui.pad(wrap, 0, 6, 0, 2);
        wrap.addView(Ui.text(c, label, 11, Ui.DIM, true));
        EditText e = new EditText(c);
        e.setText(value == null ? "" : value);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setImeOptions(Ui.IME_FIELD);
        e.setBackground(Ui.stateBg(c, Ui.BG_SOFT, Ui.CARD, 9, Ui.LINE, 1));
        e.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
        wrap.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)));
        form.addView(wrap);
        return e;
    }
}
