package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One web page on the home network that saves or restores the backup from a phone or
 * computer: many TVs have no file picker. Runs only while its dialog is open, answers
 * only with the code shown on the TV and closes after {@link #MAX_WRONG} wrong codes.
 */
public final class BackupServer {
    public interface Host {
        String export() throws Exception;
        void restore(String json) throws Exception;
        /** Too many wrong codes; the server is closed. */
        void locked();
    }

    private static final int MAX_WRONG = 5, MAX_BODY = 20 * 1024 * 1024;

    public final String address, code;
    private final ServerSocket socket;
    private final Host host;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private int wrong;

    public BackupServer(Host host) throws IOException {
        this.host = host;
        InetAddress ip = lanAddress();
        if (ip == null) throw new IOException(Lang.t("No home network found. Connect to Wi-Fi or a network cable."));
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        try { s.bind(new InetSocketAddress(ip, 8765)); }
        catch (IOException busy) {
            s.close();
            s = new ServerSocket();
            s.bind(new InetSocketAddress(ip, 0));
        }
        socket = s;
        address = "http://" + ip.getHostAddress() + ":" + s.getLocalPort();
        code = String.format(Locale.ROOT, "%06d", new SecureRandom().nextInt(1_000_000));
        Thread t = new Thread(new Runnable() {
            @Override public void run() { accept(); }
        }, "np-backup");
        t.setDaemon(true);
        t.start();
    }

    public void close() {
        try { socket.close(); } catch (IOException ignored) {}
        workers.shutdown();
    }

    private static InetAddress lanAddress() throws IOException {
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!n.isUp() || n.isLoopback() || n.isPointToPoint()) continue;
            for (InetAddress a : Collections.list(n.getInetAddresses())) {
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a;
            }
        }
        return null;
    }

    private void accept() {
        while (!socket.isClosed()) {
            try {
                final Socket c = socket.accept();
                workers.execute(new Runnable() {
                    @Override public void run() {
                        try {
                            c.setSoTimeout(10_000);
                            handle(c);
                        } catch (Exception ignored) {
                        } finally {
                            try { c.close(); } catch (IOException ignored) {}
                        }
                    }
                });
            } catch (Exception closed) { return; }
        }
    }

    private void handle(Socket c) throws Exception {
        InputStream in = c.getInputStream();
        OutputStream out = c.getOutputStream();
        String request = line(in), sent = "";
        int length = 0;
        for (int i = 0; i < 100; i++) {
            String l = line(in);
            if (l.isEmpty()) break;
            String low = l.toLowerCase(Locale.ROOT);
            if (low.startsWith("content-length:")) length = Integer.parseInt(low.substring(15).trim());
            if (low.startsWith("x-kod:")) sent = low.substring(6).trim();
        }
        if (request.startsWith("GET / ")) { reply(out, "200 OK", "text/html", page()); return; }
        boolean save = request.startsWith("POST /spara "), restore = request.startsWith("POST /aterstall ");
        if (!save && !restore) { reply(out, "404 Not Found", "text/plain", Lang.t("Not found")); return; }
        if (length < 0 || length > MAX_BODY) { reply(out, "413 Too Large", "text/plain", Lang.t("The file is too large.")); return; }
        // Without the code nothing is kept: four callers with 20 MB each would fill the memory.
        boolean known = code.equals(sent);
        byte[] body = new byte[known ? length : 8192];
        for (int off = 0, n; off < length; off += n) {
            n = known ? in.read(body, off, length - off) : in.read(body, 0, Math.min(body.length, length - off));
            if (n < 0) return;
        }
        synchronized (this) {
            if (wrong >= MAX_WRONG) return;
            if (!code.equals(sent)) {
                reply(out, "403 Forbidden", "text/plain", Lang.t("Wrong code. Enter the code shown on the TV."));
                if (++wrong >= MAX_WRONG) { close(); host.locked(); }
                return;
            }
        }
        try {
            if (save) reply(out, "200 OK", "application/json", host.export());
            else {
                host.restore(new String(body, StandardCharsets.UTF_8));
                reply(out, "200 OK", "text/plain", Lang.t("Done! Everything has been restored on the TV."));
            }
        } catch (Exception e) {
            reply(out, "400 Bad Request", "text/plain", String.valueOf(e.getMessage()));
        }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int ch; (ch = in.read()) >= 0 && ch != '\n'; ) {
            if (ch != '\r') b.write(ch);
            if (b.size() > 8192) throw new IOException("header");
        }
        return b.toString("UTF-8");
    }

    private static void reply(OutputStream out, String status, String type, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "; charset=utf-8\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\nX-Frame-Options: DENY\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(b);
        out.flush();
    }

    /** Inside a quoted text of the script. */
    private static String js(String text) { return Lang.t(text).replace("'", "\\'"); }

    private static String page() { return "<!doctype html><html lang=" + Lang.current() + "><meta charset=utf-8>"
            + "<meta name=viewport content='width=device-width,initial-scale=1'><title>NP IPTV</title><style>"
            + "body{background:#06090f;color:#eef3fa;font:18px system-ui,sans-serif;max-width:30em;margin:auto;padding:1.2em}"
            + "input,button{font:inherit;width:100%;box-sizing:border-box;padding:.8em;margin:.4em 0;border-radius:.6em;border:1px solid #2a3850;background:#121a28;color:inherit}"
            + "button{background:#35a9ff;color:#06121f;font-weight:700;border:0}h2{margin:1.4em 0 .2em}p{color:#93a2b8}#m{color:#3ed598}#m.f{color:#ff5c6c}</style>"
            + "<h1>NP IPTV</h1><label>" + Lang.t("Code on the TV") + "<input id=k inputmode=numeric autocomplete=off maxlength=6></label><p id=m role=status></p>"
            + "<h2>" + Lang.t("Save") + "</h2><p>" + Lang.t("The file contains your logins. Do not share it with anyone.") + "</p><button id=s>" + Lang.t("Save backup") + "</button>"
            + "<h2>" + Lang.t("Restore") + "</h2><p>" + Lang.t("Replaces accounts, favourites and settings on the TV.") + "</p>"
            + "<input id=f type=file accept='.json,application/json' aria-label='" + js("Backup") + "'><button id=a>" + Lang.t("Restore from the file") + "</button><script>"
            + "const $=i=>document.getElementById(i),say=(t,f)=>{$('m').textContent=t;$('m').className=f?'f':''};"
            + "async function post(u,b){const r=await fetch(u,{method:'POST',headers:{'X-Kod':$('k').value.trim()},body:b||''}),t=await r.text();if(!r.ok)throw Error(t);return t}"
            + "const run=f=>async()=>{say('" + js("Working…") + "');try{await f()}catch(e){say(e.message=='Failed to fetch'?'" + js("The TV does not answer. Is the window open on the TV?") + "':e.message,1)}};"
            + "$('s').onclick=run(async()=>{const t=await post('/spara'),l=document.createElement('a');l.href=URL.createObjectURL(new Blob([t],{type:'application/json'}));"
            + "l.download='np-iptv-'+new Date().toISOString().slice(0,10)+'.json';l.click();say('" + js("Saved in the downloads folder.") + "')});"
            + "$('a').onclick=run(async()=>{const f=$('f').files[0];if(!f)throw Error('" + js("Choose the file first.") + "');if(!confirm('" + js("Replace everything in the app on the TV?") + "'))return say('');say(await post('/aterstall',await f.text()))});"
            + "</script></html>"; }
}
