package com.npiptv.app.data;

/** Where the intro and the end credits are in one series. The viewer marks them once; the streams never say. */
public final class Marks {
    /** The intro in ms; to = 0 means not marked. */
    public long from, to;
    /** How long before the end the credits start, 0 = not marked. */
    public long credits;

    /** The next episode starts this long after marked credits have begun. */
    public static final long COUNTDOWN_MS = 15_000;

    public boolean inIntro(long pos) { return to > 0 && pos >= from && pos < to - 1000; }

    /** false = that place cannot be right, nothing is changed. */
    public boolean introStarts(long pos, long dur) {
        if (pos > dur / 2) return false;
        from = pos;
        if (to <= from) to = 0;
        return true;
    }

    public boolean introEnds(long pos, long dur) {
        if (pos > dur / 2 || pos < 2000) return false;
        to = pos;
        if (from >= to) from = 0;
        return true;
    }

    public boolean creditsStart(long pos, long dur) {
        if (pos < dur / 2 || pos >= dur - 1000) return false;
        credits = dur - pos;
        return true;
    }

    /** What is left when an episode counts as over. Without a mark: a minute, half of that for short episodes. */
    public long endMs(long dur) {
        return credits > 0 && credits < dur / 2 ? credits : dur >= 15 * 60_000 ? 60_000 : 30_000;
    }

    /** A film: its credits are some minutes long. */
    public static long filmEndMs(long dur) { return Math.max(30_000, dur * 3 / 100); }
}
