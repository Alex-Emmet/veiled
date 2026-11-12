package net.methanium.veiled.debug.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Multi-writer timing windows have a synchronized drain boundary, independent of local history. */
public final class StageWindowAccumulator {
    private static final DiagnosticStage[] STAGES = DiagnosticStage.values();
    public record Window(DiagnosticStage stage, long count, long sumNanos, long maximumNanos, long units, List<Long> histogram) {}
    private final long[] counts = new long[STAGES.length], sums = new long[STAGES.length];
    private final long[] maxima = new long[STAGES.length], units = new long[STAGES.length];
    private final long[][] buckets = new long[STAGES.length][Long.SIZE];

    public synchronized void record(DiagnosticStage stage, long nanos, long workUnits) {
        if (stage == null || nanos <= 0 || workUnits < 0) return;
        int i = stage.ordinal(); counts[i]++; sums[i] += nanos; maxima[i] = Math.max(maxima[i], nanos); units[i] += workUnits;
        buckets[i][Math.min(63, Long.SIZE - Long.numberOfLeadingZeros(nanos))]++;
    }

    public synchronized List<Window> drain() {
        var result = new ArrayList<Window>();
        for (var stage : STAGES) {
            int i = stage.ordinal();
            if (counts[i] != 0) result.add(new Window(stage, counts[i], sums[i], maxima[i], units[i], Arrays.stream(buckets[i]).boxed().toList()));
            counts[i] = sums[i] = maxima[i] = units[i] = 0;
            Arrays.fill(buckets[i], 0);
        }
        return List.copyOf(result);
    }
}
