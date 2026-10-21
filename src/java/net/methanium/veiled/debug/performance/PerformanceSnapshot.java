package net.methanium.veiled.debug.performance;

import java.util.List;
import java.util.Map;

/** A copied, weakly consistent report. No mutable aggregation state escapes. */
public record PerformanceSnapshot(Map<PerformanceStage, Metric> execution,
        Map<PerformanceStage, Metric> queueWait, Map<PerformanceStage, Metric> wall,
        List<StartupTrace.Snapshot> startups, Map<PerformanceCounter, Long> counters,
        List<PublicationReport> publications, Map<PerformanceGauge, Long> gauges) {
    public PerformanceSnapshot(Map<PerformanceStage, Metric> execution, Map<PerformanceStage, Metric> queueWait,
            Map<PerformanceStage, Metric> wall, List<StartupTrace.Snapshot> startups, Map<PerformanceCounter, Long> counters) {
        this(execution, queueWait, wall, startups, counters, List.of(), Map.of());
    }
    public PerformanceSnapshot {
        execution = Map.copyOf(execution);
        queueWait = Map.copyOf(queueWait);
        wall = Map.copyOf(wall);
        startups = List.copyOf(startups);
        counters = Map.copyOf(counters);
        publications = List.copyOf(publications); gauges = Map.copyOf(gauges);
    }

    public record Metric(long count, long totalNanos, long maximumNanos, List<Long> histogram) {
        public Metric { histogram = List.copyOf(histogram); }
        public long percentile(double fraction) {
            if (count == 0) return 0;
            long target = Math.max(1, (long) Math.ceil(count * fraction)), seen = 0;
            for (int i = 0; i < histogram.size(); i++) {
                seen += histogram.get(i);
                if (seen >= target) return i >= 63 ? Long.MAX_VALUE : (1L << i) - 1;
            }
            return maximumNanos;
        }
    }
}
