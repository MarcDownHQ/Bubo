package dev.marcdown.bubo.player;

/** Maps sender timestamps to a player timeline that starts at zero and, when live, never has holes. */
final class Timeline {
    static final long DROP = Long.MIN_VALUE;
    private static final long GAP_US = 300_000, FRAME_US = 20_000;

    private final boolean live;
    private boolean started;
    private long last;
    private volatile long shift;

    Timeline(boolean live) { this.live = live; }

    long map(long pts, boolean opensVideo) {
        if (!started) {
            if (!opensVideo) return DROP;
            started = true;
            shift = pts;
            last = pts;
        }
        if (live && pts > last + GAP_US) shift += pts - last - FRAME_US;
        last = Math.max(last, pts);
        return pts < shift ? DROP : pts - shift;
    }

    long sender(long position) { return position + shift; }
}
