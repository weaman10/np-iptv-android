package com.npiptv.app.data;

import java.util.ArrayList;
import java.util.List;

/** All shared data types. Deliberately small and JSON-friendly. */
public final class Models {
    private Models() {}

    public static final class Profile {
        public String kind = "xtream";     // xtream | m3u
        public String name = "";
        public String server = "";
        public String user = "";
        public String pass = "";
        public String m3uUrl = "";
        public String epgUrl = "";

        public boolean isXtream() { return "xtream".equals(kind); }
    }

    public static final class Category {
        public String id;
        public String name;
        public Category(String id, String name) { this.id = id; this.name = name; }
    }

    public static final class Channel {
        public String id = "";
        public String name = "";
        public String logo = "";
        public String group = "";
        public String epgId = "";
        public String num = "";
        public boolean archive;
        public String url = "";     // used by M3U sources only
        /** Transient cache of the EPG lookup key (see Epg.programsFor). */
        public transient String epgKey;
        /** rowid in the catalogue (keyset pagination); 0 when not read from the database. */
        public transient long row;
    }

    public static final class Movie {
        public String id = "";
        public String name = "";
        public String poster = "";
        public String ext = "mp4";
        public String rating = "";
        public String plot = "";
        public String group = "";
        /* filled by get_vod_info when the detail panel opens */
        public String cast = "";
        public String director = "";
        public String genre = "";
        public String duration = "";
        public String released = "";
        public String backdrop = "";
        public String trailer = "";
        /** yyyymmdd as the catalogue sorts by, 0 = unknown. */
        public transient int when;
        /** Transient cache of Titles.key. */
        public transient String titleKey;
        /** rowid in the catalogue (keyset pagination). */
        public transient long row;
    }

    public static final class Series {
        public String id = "";
        public String name = "";
        public String poster = "";
        public String plot = "";
        public String cast = "";
        public String director = "";
        public String genre = "";
        public String released = "";
        public String backdrop = "";
        public String rating = "";
        public String group = "";
        /** from get_series_info when the provider has one (empty otherwise). */
        public String trailer = "";
        /** rowid in the catalogue (keyset pagination). */
        public transient long row;
    }

    public static final class Episode {
        public String id = "";
        public String title = "";
        public int season;
        public int episode;
        public String ext = "mp4";
        public String poster = "";
        public String plot = "";
    }

    public static final class Season {
        public int number;
        public final List<Episode> episodes = new ArrayList<>();
    }

    /** The episode after {@code id}, across seasons; null after the last one. */
    public static Episode nextEpisode(List<Season> seasons, String id) {
        boolean found = false;
        for (Season s : seasons) {
            for (Episode e : s.episodes) {
                if (found) return e;
                found = e.id.equals(id);
            }
        }
        return null;
    }

    /** The episode a saved place belongs to, null when it is not in the list. */
    public static Episode episode(List<Season> seasons, Progress p) {
        if (p != null) for (Season s : seasons) for (Episode e : s.episodes) if (e.id.equals(p.id)) return e;
        return null;
    }

    public static final class Program {
        public long start;
        public long end;
        public String title = "";
        public String desc = "";

        public boolean isNow(long t) { return start <= t && end > t; }
    }

    public static final class Progress {
        public String key = "";
        public String type = "";     // live | vod | series
        public String id = "";
        /** Series the episode belongs to; empty for films and rows saved before 1.9.8. */
        public String seriesId = "";
        public String title = "";
        public String subtitle = "";
        public String logo = "";
        public String url = "";
        public String ext = "mp4";
        public long position;
        public long duration;
        public long updated;
    }
}
