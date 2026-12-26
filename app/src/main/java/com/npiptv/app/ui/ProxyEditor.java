package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.npiptv.app.App;
import com.npiptv.app.data.Http;
import com.npiptv.app.data.Net;
import com.npiptv.app.data.UpdateChecker;
import com.npiptv.app.data.Util;

/** The user's own proxy: from the first-run screen and from Inställningar → Konto. */
final class ProxyEditor {
    private ProxyEditor() {}

    private static final String[] TYPES = {"", "http", "socks"};
    private static final String[] LABELS = {Lang.t("None"), "HTTP", "SOCKS5"};

    static String summary() {
        Net.Config p = App.get().store.proxy();
        return p.on() ? ("socks".equals(p.type) ? "SOCKS5" : "HTTP") + "  ·  " + p.host + ":" + p.port : Lang.t("None");
    }

    static void open(final Context c, final Runnable saved) {
        final Net.Config old = App.get().store.proxy();
        final Dialog d = Dialogs.base(c);
        LinearLayout p = Dialogs.panel(c);
        p.addView(Ui.text(c, Lang.t("Own proxy"), 22, Ui.TEXT, true));
        p.addView(Ui.text(c, Lang.t("Everything the app loads goes through the proxy. A VPN app on the TV works without any setting here."),
                12, Ui.DIM, false));

        final String[] type = {old.type};
        LinearLayout types = Ui.row(c, 8);
        types.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 4));
        final TextView[] chips = new TextView[TYPES.length];
        final LinearLayout fields = Ui.col(c);
        final Runnable paint = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < chips.length; i++) {
                    boolean on = TYPES[i].equals(type[0]);
                    chips[i].setTextColor(on ? Ui.TEXT : Ui.DIM);
                    chips[i].setBackground(Ui.ringBg(c, on ? Ui.alpha(Ui.accent(c), 0x33) : Ui.CARD, Ui.CARD_FOCUS, 9,
                            on ? Ui.accent(c) : Ui.LINE));
                }
                fields.setVisibility(type[0].isEmpty() ? View.GONE : View.VISIBLE);
            }
        };
        for (int i = 0; i < TYPES.length; i++) {
            final String t = TYPES[i];
            chips[i] = Ui.text(c, LABELS[i], 14, Ui.DIM, true);
            Ui.pad(chips[i], 18, 9, 18, 9);
            Ui.focusable(chips[i]);
            chips[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { type[0] = t; paint.run(); }
            });
            types.addView(chips[i]);
        }
        p.addView(types);

        LinearLayout first = Ui.row(c, 0), second = Ui.row(c, 0);
        final EditText host = field(c, first, Lang.t("Address"), old.host, 3), port = field(c, first, "Port", old.port > 0 ? "" + old.port : "", 1);
        final EditText user = field(c, second, Lang.t("Username (optional)"), old.user, 1), pass = field(c, second, Lang.t("Password (optional)"), old.pass, 1);
        host.setInputType(SetupScreen.URL);
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        fields.addView(first);
        fields.addView(second);
        p.addView(fields);
        final TextView status = Ui.text(c, "", 13, Ui.DIM, false);
        status.setPadding(0, Ui.dp(c, 8), 0, 0);
        p.addView(status);

        final class Form {
            /** Null, with a message on screen, when something is missing. */
            Net.Config read() {
                Net.Config n = new Net.Config();
                n.user = user.getText().toString().trim();
                n.pass = pass.getText().toString();
                n.type = type[0];
                if (n.type.isEmpty()) return new Net.Config();
                if (Net.parse(host.getText().toString(), port.getText().toString(), n)) return n;
                status.setTextColor(Ui.DANGER);
                status.setText(Lang.t("Enter the proxy address and port, for example 192.168.1.10 and 1080."));
                return null;
            }
        }
        final Form form = new Form();
        LinearLayout buttons = Ui.row(c, 10);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, Ui.dp(c, 16), 0, 0);
        TextView cancel = Dialogs.button(c, Lang.t("Cancel"), false), test = Dialogs.button(c, Lang.t("Test"), false), save = Dialogs.button(c, Lang.t("Save"), true);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Net.Config n = form.read();
                if (n == null) return;
                Net.use(n);   // put back when the dialog closes
                status.setTextColor(Ui.DIM);
                status.setText(Lang.t("Testing…"));
                final long t0 = System.currentTimeMillis();
                App.get().bg(new App.Job<String>() {
                    @Override public String run() throws Exception { return Http.get(UpdateChecker.MANIFEST_URL, 12000); }
                }, new App.Done<String>() {
                    @Override public void done(String value, Exception e) {
                        if (!d.isShowing()) return;
                        status.setTextColor(e == null ? Ui.OK : Ui.DANGER);
                        status.setText(e == null ? Lang.t("Works (") + (System.currentTimeMillis() - t0) + " ms)" : Util.netError(e));
                    }
                });
            }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Net.Config n = form.read();
                if (n == null) return;
                App.get().store.setProxy(n);
                d.dismiss();
                saved.run();
            }
        });
        for (TextView b : new TextView[]{cancel, test, save}) buttons.addView(b);
        p.addView(buttons);
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface di) { Net.use(App.get().store.proxy()); }
        });
        paint.run();
        Dialogs.show(d, p);
        for (int i = 0; i < TYPES.length; i++) if (TYPES[i].equals(type[0])) Dialogs.focus(chips[i]);
    }

    private static EditText field(Context c, LinearLayout row, String label, String value, float weight) {
        LinearLayout cell = Ui.col(c);
        cell.setPadding(0, 0, Ui.dp(c, 10), 0);
        EditText e = SourceEditor.field(c, cell, label, value);
        row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return e;
    }
}
