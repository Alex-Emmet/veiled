package net.methanium.veiled.debug.client;

import java.util.Arrays;

/** Client-thread owned. Adding a completed interval performs no I/O or allocation. */
public final class FrameWindowAccumulator {
    public enum Coverage {
        ACTIVE_WORLD, ACTIVE_UI, TRANSITION, LOADING, PAUSED, UNFOCUSED, MINIMIZED, UNKNOWN
    }

    public record Window(long[] countByCoverage, long[] nanosByCoverage,
                         long[] durationUpperBoundsNanos, long[] activeDurationBuckets,
                         long activeFrames, long activeNanos, long maximumActiveNanos,
                         long budgetedFrames, long budgetedNanos, long overBudgetFrames,
                         long excessBudgetNanos, long invalidIntervals) {
        public Window {
            countByCoverage = countByCoverage.clone();
            nanosByCoverage = nanosByCoverage.clone();
            durationUpperBoundsNanos = durationUpperBoundsNanos.clone();
            activeDurationBuckets = activeDurationBuckets.clone();
        }
        @Override public long[] countByCoverage() { return countByCoverage.clone(); }
        @Override public long[] nanosByCoverage() { return nanosByCoverage.clone(); }
        @Override public long[] durationUpperBoundsNanos() { return durationUpperBoundsNanos.clone(); }
        @Override public long[] activeDurationBuckets() { return activeDurationBuckets.clone(); }
    }

    private final long[] upperBounds;
    private final long[] buckets;
    private final long[] counts = new long[Coverage.values().length];
    private final long[] elapsed = new long[Coverage.values().length];
    private long activeFrames, activeNanos, maximumActiveNanos;
    private long budgetedFrames, budgetedNanos, overBudgetFrames, excessBudgetNanos, invalidIntervals;

    public FrameWindowAccumulator(long[] durationUpperBoundsNanos) {
        upperBounds = durationUpperBoundsNanos.clone();
        long previous = 0;
        for (long bound : upperBounds) {
            if (bound <= previous) throw new IllegalArgumentException("Bounds must increase and be positive");
            previous = bound;
        }
        buckets = new long[upperBounds.length + 1];
    }

    public void add(long intervalNanos, Coverage coverage, long targetBudgetNanos, long allowedOvershootNanos) {
        if (intervalNanos <= 0 || coverage == null || targetBudgetNanos < 0 || allowedOvershootNanos < 0) {
            invalidIntervals++;
            return;
        }
        counts[coverage.ordinal()]++;
        elapsed[coverage.ordinal()] += intervalNanos;
        if (coverage != Coverage.ACTIVE_WORLD && coverage != Coverage.ACTIVE_UI) return;
        activeFrames++;
        activeNanos += intervalNanos;
        maximumActiveNanos = Math.max(maximumActiveNanos, intervalNanos);
        int found = Arrays.binarySearch(upperBounds, intervalNanos);
        buckets[found >= 0 ? found : -found - 1]++;
        if (targetBudgetNanos == 0) return;
        budgetedFrames++;
        budgetedNanos += intervalNanos;
        long threshold = targetBudgetNanos > Long.MAX_VALUE - allowedOvershootNanos
            ? Long.MAX_VALUE : targetBudgetNanos + allowedOvershootNanos;
        if (intervalNanos > threshold) {
            overBudgetFrames++;
            excessBudgetNanos += intervalNanos - targetBudgetNanos;
        }
    }

    public Window drain() {
        var result = new Window(counts, elapsed, upperBounds, buckets, activeFrames, activeNanos,
            maximumActiveNanos, budgetedFrames, budgetedNanos, overBudgetFrames, excessBudgetNanos, invalidIntervals);
        Arrays.fill(counts, 0);
        Arrays.fill(elapsed, 0);
        Arrays.fill(buckets, 0);
        activeFrames = activeNanos = maximumActiveNanos = 0;
        budgetedFrames = budgetedNanos = overBudgetFrames = excessBudgetNanos = invalidIntervals = 0;
        return result;
    }
}
