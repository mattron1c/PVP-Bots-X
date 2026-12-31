package org.altarsmp.pbx.ai;

import org.altarsmp.pbx.PbxMod;

/**
 * Shared per-tick CPU budget for the expensive things - grid path searches
 * and tunnel plans. With a hundred bots all hitting a wall in the same tick,
 * a few search now and the rest wait a tick or two instead of spiking the
 * server. Also keeps the timing numbers for /pbx perf.
 */
public final class Budget {
    private Budget() {
    }

    private static long tick = -1;
    private static int searches;

    /** Brain time, nanoseconds, summed over the last 100 ticks. */
    private static final long[] brainNanos = new long[100];
    private static long brainThisTick;
    private static int searchesLast;

    private static void roll() {
        var s = PbxMod.bots().server();
        long now = s == null ? 0 : s.getTickCount();
        if (now != tick) {
            if (tick >= 0) brainNanos[(int) (tick % brainNanos.length)] = brainThisTick;
            searchesLast = searches;
            tick = now;
            searches = 0;
            brainThisTick = 0;
        }
    }

    private static int load;
    private static long loadAt = -100;

    /**
     * How hard the server is struggling: 0 = fine (under 40 ms a tick), 1 = busy (40+), 2 = lagging (48+).
     * Re-read once a second from the server's smoothed tick time.
     */
    public static int load() {
        var s = PbxMod.bots().server();
        if (s == null) return 0;
        long now = s.getTickCount();
        if (now - loadAt >= 20 || now < loadAt) {
            loadAt = now;
            float ms = s.getCurrentSmoothedTickTime();
            load = ms >= 48 ? 2 : ms >= 40 ? 1 : 0;
        }
        return load;
    }

    /** May this bot run a path search this tick? */
    public static boolean search() {
        roll();
        if (searches >= Math.max(1, PbxMod.config().pathSearchesPerTick)) return false;
        searches++;
        return true;
    }

    public static void brainTime(long nanos) {
        roll();
        brainThisTick += nanos;
    }

    /** Average milliseconds per tick spent in bot brains over the last 5 seconds. */
    public static double brainMs() {
        long sum = 0;
        for (long n : brainNanos) sum += n;
        return sum / (double) brainNanos.length / 1.0e6;
    }

    public static int searchesLastTick() {
        return searchesLast;
    }
}
