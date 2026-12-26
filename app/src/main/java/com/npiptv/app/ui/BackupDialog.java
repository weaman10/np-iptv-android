package com.npiptv.app.ui;

import com.npiptv.app.Lang;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;

import com.npiptv.app.App;
import com.npiptv.app.data.BackupServer;
import com.npiptv.app.data.HealthTest;

/** Save or restore everything from a phone; see {@link BackupServer}. */
final class BackupDialog {
    private BackupDialog() {}

    static void open(final Context c, final Runnable restored) {
        final BackupServer[] server = new BackupServer[1];
        final Dialogs.Status[] box = new Dialogs.Status[1];
        final BackupServer.Host host = new BackupServer.Host() {
            @Override public String export() throws Exception { return App.get().store.exportBackup(); }
            @Override public void restore(String json) throws Exception {
                App.get().store.importBackup(json);
                App.get().ui(new Runnable() {
                    @Override public void run() {
                        box[0].dismiss();
                        HealthTest.get(c).stop();
                        restored.run();
                    }
                });
            }
            @Override public void locked() {
                App.get().ui(new Runnable() {
                    @Override public void run() { box[0].set(Lang.t("Too many wrong codes. Close this window and open it again.")); }
                });
            }
        };
        App.get().bg(new App.Job<BackupServer>() {
            @Override public BackupServer run() throws Exception { return new BackupServer(host); }
        }, new App.Done<BackupServer>() {
            @Override public void done(BackupServer s, Exception e) {
                if (e != null) { Dialogs.info(c, Lang.t("Backup"), e.getMessage()); return; }
                if (c instanceof Activity && ((Activity) c).isFinishing()) { s.close(); return; }
                server[0] = s;
                box[0] = Dialogs.status(c, Lang.t("Backup"), Lang.t("1. Open this address on your phone or computer, on the same network:\n")
                        + s.address + Lang.t("\n\n2. Enter the code:  ") + s.code
                        + Lang.t("\n\n3. Choose Save or Restore.\n\nKeep this window open until you are done."), null);
                box[0].dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override public void onDismiss(DialogInterface d) { server[0].close(); }
                });
            }
        });
    }
}
