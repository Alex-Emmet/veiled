package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

public final class RetryPolicy {
    public static final long ANCILLARY_INITIAL_TICKS = 20L;
    static final long ANCILLARY_MAX_TICKS = 20L * 30L;
    public static final long FAILED_START_INITIAL_TICKS = 20L;
    static final long FAILED_START_MAX_TICKS = 20L * 10L;
    static final long WARNING_INTERVAL_TICKS = 20L * 60L * 10L;
    static final long FINISH_INITIAL_TICKS = 20L;
    static final long FINISH_MAX_TICKS = 20L * 10L;

    private RetryPolicy() {}

    public static long ancillaryDelay(int failures) {
        int shift = Math.min(failures, 4);
        return Math.min(ANCILLARY_INITIAL_TICKS << shift, ANCILLARY_MAX_TICKS);
    }

    public static long failedStartDelay(int failures) {
        int shift = Math.min(Math.max(failures - 1, 0), 3);
        return Math.min(FAILED_START_INITIAL_TICKS << shift, FAILED_START_MAX_TICKS);
    }

    public static long finishDelay(int failures) {
        int shift = Math.min(Math.max(failures - 1, 0), 4);
        return Math.min(FINISH_INITIAL_TICKS << shift, FINISH_MAX_TICKS);
    }

    public static boolean shouldLog(int failures, long tick, long lastLogTick) {
        if (failures <= 3) return true;
        if ((failures & (failures - 1)) == 0) return true;
        return tick - lastLogTick >= WARNING_INTERVAL_TICKS;
    }
}
