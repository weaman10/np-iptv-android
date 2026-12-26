package com.npiptv.app.ui;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/** Shared trailer opening for movies and series: provider link, else a YouTube search. */
final class Trailers {
    private Trailers() {}

    /**
     * Opens the provider trailer (bare YouTube id or full link) if there is one,
     * otherwise a YouTube search for "query trailer". Tells the user if nothing opens.
     */
    static void open(Context c, String trailer, String query, String missingText) {
        String u = trailer == null ? "" : trailer.trim();
        if ("null".equalsIgnoreCase(u)) u = "";
        if (!u.isEmpty()) {
            if (!u.startsWith("http")) u = "https://www.youtube.com/watch?v=" + u;
        } else {
            String q = query == null ? "" : query.trim();
            if (q.isEmpty()) {
                Dialogs.info(c, "Trailer", missingText);
                return;
            }
            u = "https://www.youtube.com/results?search_query=" + Uri.encode(q);
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e) {
            Dialogs.info(c, "Trailer", missingText);
        }
    }
}
