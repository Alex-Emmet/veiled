package net.methanium.veiled.debug.performance;

import java.util.Arrays;

/** A synchronized interval boundary prevents concurrent writers losing samples during drain. */
final class WindowAccumulator {
    private final long[] buckets = new long[Long.SIZE];
    private long count, totalNanos, maximumNanos;

    synchronized void record(long nanos) {
        if (nanos < 0) return;
        count++;
        totalNanos += nanos;
        maximumNanos = Math.max(maximumNanos, nanos);
        int bucket = nanos == 0 ? 0 : Long.SIZE - Long.numberOfLeadingZeros(nanos);
        buckets[Math.min(Long.SIZE - 1, bucket)]++;
    }

    synchronized PerformanceSnapshot.Metric drain() {
        var result = new PerformanceSnapshot.Metric(count, totalNanos, maximumNanos,
            Arrays.stream(buckets).boxed().toList());
        count = totalNanos = maximumNanos = 0;
        Arrays.fill(buckets, 0);
        return result;
    }
}
