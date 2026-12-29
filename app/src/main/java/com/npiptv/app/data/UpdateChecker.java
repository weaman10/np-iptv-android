package com.npiptv.app.data;

import com.npiptv.app.Lang;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import com.npiptv.app.App;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Manual update check. All network/IO runs on the caller's (background) thread;
 * this class never starts threads of its own.
 */
public final class UpdateChecker {
    private UpdateChecker() {}

    public static final String MANIFEST_URL =
            "https://raw.githubusercontent.com/weaman10/np-iptv-releases/main/update.json";
    public static final String MANIFEST_URL_ALT =
            "https://cdn.jsdelivr.net/gh/weaman10/np-iptv-releases@main/update.json";
    /**
     * Contents API first: raw.githubusercontent and jsDelivr are CDN-cached for a
     * few minutes, so right after a release they may still serve the old file. The
     * API answers from the repo itself (no auth needed for a public repo).
     */
    public static final String MANIFEST_URL_API =
            "https://api.github.com/repos/weaman10/np-iptv-releases/contents/update.json";

    private static final int TIMEOUT_MS = 15000;
    private static final int MAX_MANIFEST = 64 * 1024;

    /** Last fetched manifest text (for troubleshooting). */
    /** Reason for the last failure (Swedish, user-facing). */
    public static volatile String lastError = "";

    public interface ProgressListener { void onProgress(int percent); }
    public interface CancelCheck { boolean isCancelled(); }

    /** Hosts allowed for the APK download (https only). */
    private static final String[] APK_HOSTS = {
            "github.com", "objects.githubusercontent.com", "codeload.github.com",
            "release-assets.githubusercontent.com"
    };

    /** Last verified download, reused if the same version is requested again. */
    private static File reuseFile;
    private static int reuseVersionCode;
    private static String reuseSha;

    public static class Info {
        public int versionCode;
        public String versionName, apk, sha256, notes;
        public long size;
        public boolean mandatory;
    }

    public static Info fetch() {
        lastError = "";
        String[] urls = { MANIFEST_URL_API, MANIFEST_URL, MANIFEST_URL_ALT };
        StringBuilder errs = new StringBuilder();
        for (String base : urls) {
            try {
                String text = getText(base + (base.contains("?") ? "&" : "?") + "t="
                        + System.currentTimeMillis());
                if (MANIFEST_URL_API.equals(base)) text = unwrapApi(text);
                JSONObject o = new JSONObject(text);
                Info i = new Info();
                i.versionCode = o.optInt("versionCode", 0);
                i.versionName = o.optString("versionName", "");
                i.apk = o.optString("apk", "");
                i.sha256 = o.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
                i.size = o.optLong("size", 0);
                i.notes = cleanNotes(o.optString("notes_" + Lang.current(),
                        Lang.current().equals("sv") ? o.optString("notes", "") : o.optString("notes_en", o.optString("notes", ""))));
                i.mandatory = o.optBoolean("mandatory", false);
                if (i.versionCode <= 0 || i.apk.isEmpty()) throw new IOException(Lang.t("the update file is incomplete"));
                if (!isAllowedApkUrl(i.apk)) {
                    lastError = Lang.t("Invalid download address");
                    return null;
                }
                return i;
            } catch (Exception e) {
                if (errs.length() > 0) errs.append("; ");
                errs.append(hostOf(base)).append(": ").append(msg(e));
            }
        }
        lastError = errs.toString();
        return null;
    }

    /** Literal "\n" (escaped twice in JSON) becomes a real line break; trims ends only. */
    static String cleanNotes(String s) {
        if (s == null) return "";
        return s.replace("\\r\\n", "\n").replace("\\n", "\n").replace("\r\n", "\n").trim();
    }

    /** The contents API wraps the file as {"content":"<base64>"}. */
    private static String unwrapApi(String body) throws IOException {
        try {
            JSONObject wrap = new JSONObject(body);
            String b64 = wrap.optString("content", "").replace("\n", "").replace("\r", "");
            if (b64.isEmpty()) throw new IOException(Lang.t("empty answer from GitHub"));
            return new String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(Lang.t("could not read the answer from GitHub"));
        }
    }

    public static int installedVersionCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    public static String installedVersionName(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    static boolean isAllowedApkUrl(String url) {
        try {
            URL u = new URL(url);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            for (String a : APK_HOSTS) if (a.equals(h)) return true;
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static final Object DOWNLOAD_LOCK = new Object();

    /**
     * One download at a time: a cancelled run may still be reading when the user
     * presses "Uppdatera" again, and two runs would share the same file path.
     */
    public static File download(Info info, ProgressListener l, CancelCheck cancel) {
        synchronized (DOWNLOAD_LOCK) {
            return downloadExclusive(info, l, cancel);
        }
    }

    private static File downloadExclusive(Info info, ProgressListener l, CancelCheck cancel) {
        lastError = "";
        if (info == null || info.apk == null || info.apk.isEmpty()) {
            lastError = Lang.t("No download link in the update information.");
            return null;
        }
        if (!isAllowedApkUrl(info.apk)) {
            lastError = Lang.t("Invalid download address");
            return null;
        }
        if (info.sha256 == null || info.sha256.isEmpty()) {
            lastError = Lang.t("Download failed: the file cannot be verified");
            return null;
        }
        Context ctx = App.get();
        File dir = new File(ctx.getCacheDir(), "update");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            lastError = Lang.t("Could not create the download folder.");
            return null;
        }
        String name = (info.versionName == null || info.versionName.isEmpty())
                ? String.valueOf(info.versionCode) : info.versionName.replaceAll("[^0-9A-Za-z._-]", "_");
        File out = new File(dir, "np-iptv-" + name + ".apk");
        // Reuse an already verified file for the same version.
        synchronized (UpdateChecker.class) {
            if (reuseFile != null && reuseVersionCode == info.versionCode
                    && reuseSha != null && reuseSha.equalsIgnoreCase(info.sha256) && reuseFile.isFile()) {
                try {
                    if (sha256(reuseFile).equalsIgnoreCase(info.sha256)) {
                        if (l != null) l.onProgress(100);
                        return reuseFile;
                    }
                } catch (Exception ignored) {}
            }
            reuseFile = null;
        }
        // Remove leftovers from earlier downloads (other versions and partial files).
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        File part = new File(dir, out.getName() + ".part");
        part.delete();
        HttpURLConnection c = null;
        try {
            c = open(info.apk);
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("HTTP " + code);
            // Final URL after redirects must also be an allowed host; check it before
            // the body is read so a foreign redirect is rejected immediately.
            if (!isAllowedApkUrl(c.getURL().toString())) throw new IOException(Lang.t("invalid download address"));
            long total = info.size > 0 ? info.size : c.getContentLength();
            InputStream in = c.getInputStream();
            OutputStream os = new FileOutputStream(part);
            try {
                byte[] buf = new byte[65536];
                long done = 0;
                int last = -1, n;
                while ((n = in.read(buf)) > 0) {
                    if (cancel != null && cancel.isCancelled()) throw new CancelledException();
                    os.write(buf, 0, n);
                    done += n;
                    if (l != null && total > 0) {
                        int p = (int) Math.min(100, done * 100 / total);
                        if (p != last) { last = p; l.onProgress(p); }
                    }
                }
            } finally {
                try { os.close(); } catch (Exception ignored) {}
                try { in.close(); } catch (Exception ignored) {}
            }
            if (info.size > 0 && part.length() != info.size) {
                throw new IOException(Lang.t("wrong size (") + part.length() + Lang.t(" of ") + info.size + Lang.t(" bytes)"));
            }
            if (cancel != null && cancel.isCancelled()) throw new CancelledException();
            String got = sha256(part);
            if (!got.equalsIgnoreCase(info.sha256)) throw new IOException(Lang.t("the file is damaged, try again"));
            // Only a fully verified file gets the real name, so a half-written .part
            // can never be mistaken for (or reused as) a finished download.
            if (out.exists() && !out.delete()) throw new IOException(Lang.t("could not replace the old file"));
            if (!part.renameTo(out)) throw new IOException(Lang.t("could not save the file"));
            synchronized (UpdateChecker.class) {
                reuseFile = out;
                reuseVersionCode = info.versionCode;
                reuseSha = info.sha256;
            }
            if (l != null) l.onProgress(100);
            return out;
        } catch (CancelledException e) {
            part.delete();
            lastError = Lang.t("The download was cancelled.");
            return null;
        } catch (Exception e) {
            part.delete();
            lastError = Lang.t("Download failed: ") + msg(e);
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Opens Android's install dialog. Returns false (with lastError) if the user must allow it first. */
    public static boolean install(Context ctx, File apk) {
        lastError = "";
        try {
            if (Build.VERSION.SDK_INT >= 26 && !ctx.getPackageManager().canRequestPackageInstalls()) {
                try {
                    Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + ctx.getPackageName()));
                    s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(s);
                } catch (Exception ignored) {}
                lastError = Lang.t("Allow NP IPTV to install unknown apps, then choose Check for updates again.");
                return false;
            }
            Uri uri;
            if (Build.VERSION.SDK_INT >= 24) {
                uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".updates", apk);
            } else {   // the installer there only takes files, and has to be allowed to read this one
                apk.setReadable(true, false);
                apk.getParentFile().setExecutable(true, false);
                uri = Uri.fromFile(apk);
            }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            lastError = Lang.t("Could not start the installation: ") + msg(e);
            return false;
        }
    }

    private static final class CancelledException extends IOException {}

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = Net.open(url);
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setInstanceFollowRedirects(true);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "np-iptv");
        c.setRequestProperty("Accept", "*/*");
        return c;
    }

    private static String getText(String url) throws IOException {
        HttpURLConnection c = open(url);
        try {
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_MANIFEST) throw new IOException(Lang.t("the answer is too large"));
                }
            } finally {
                in.close();
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            in.close();
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }

    private static String hostOf(String url) {
        try { return new URL(url).getHost(); } catch (Exception e) { return url; }
    }

    private static String msg(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }
}
