package com.npiptv.app.data;

import com.npiptv.app.Lang;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** Subtitles from opensubtitles.com with the user's own API key. */
public final class OpenSubs {
    private static final String API = "https://api.opensubtitles.com/api/v1/";
    private static final int MAX_FILE = 4 * 1024 * 1024;

    public static final class Hit {
        public String language = "", release = "";
        long fileId;
    }

    private OpenSubs() {}

    /** In alphabetical order, otherwise the service answers with a redirect. */
    private static String languages() {
        String own = Lang.current();
        return own.equals("en") ? own : own.compareTo("en") < 0 ? own + ",en" : "en," + own;
    }

    /** Hits in the language of the app and in English, most downloaded first. season 0 = a film; year 0 = unknown. */
    public static List<Hit> search(String key, String title, int year, int season, int episode) throws Exception {
        String q = "episode_number=" + episode + "&languages=" + languages() + "&order_by=download_count&query="
                + URLEncoder.encode(title.toLowerCase(java.util.Locale.ROOT), "UTF-8") + "&season_number=" + season;
        if (season == 0) {
            q = "languages=" + languages() + "&order_by=download_count&query="
                    + URLEncoder.encode(title.toLowerCase(java.util.Locale.ROOT), "UTF-8")
                    + "&type=movie" + (year > 0 ? "&year=" + year : "");
        }
        JSONArray data = new JSONObject(new String(call(API + "subtitles?" + q, key, null), "UTF-8")).getJSONArray("data");
        List<Hit> own = new ArrayList<>(), rest = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject a = data.getJSONObject(i).getJSONObject("attributes");
            JSONArray files = a.optJSONArray("files");
            if (files == null || files.length() == 0) continue;
            Hit hit = new Hit();
            hit.language = a.optString("language");
            hit.release = a.optString("release");
            hit.fileId = files.getJSONObject(0).getLong("file_id");
            (Lang.current().equals(hit.language) ? own : rest).add(hit);
        }
        own.addAll(rest);
        return own;
    }

    public static Subtitles download(String key, Hit hit) throws Exception {
        JSONObject r = new JSONObject(new String(call(API + "download", key,
                new JSONObject().put("file_id", hit.fileId).put("sub_format", "srt").toString()), "UTF-8"));
        String link = r.getString("link");
        if (!link.startsWith("https://")) throw new IOException(Lang.t("Unexpected answer from OpenSubtitles"));
        Subtitles s = Subtitles.parse(call(link, null, null));   // the key stays with the API
        if (s == null) throw new IOException(Lang.t("The file contains no text"));
        return s;
    }

    private static byte[] call(String url, String key, String body) throws Exception {
        HttpURLConnection c = Net.open(url);
        try {
            c.setConnectTimeout(10_000);
            c.setReadTimeout(15_000);
            c.setRequestProperty("User-Agent", "NPIPTV v2.0");
            c.setRequestProperty("Accept", "*/*");
            if (key != null) c.setRequestProperty("Api-Key", key);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.getOutputStream().write(body.getBytes("UTF-8"));
            }
            int code = c.getResponseCode();
            if (code == 401 || code == 403) throw new IOException(Lang.t("OpenSubtitles does not accept the key"));
            if (code == 406 || code == 429) throw new IOException(Lang.t("Today's OpenSubtitles downloads are used up"));
            if (code != 200) throw new IOException(Lang.t("OpenSubtitles answered ") + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (out.size() + n > MAX_FILE) throw new IOException(Lang.t("The file is too large"));
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            }
        } finally { c.disconnect(); }
    }
}
