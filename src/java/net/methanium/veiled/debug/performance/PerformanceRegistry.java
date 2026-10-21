package net.methanium.veiled.debug.performance;

import java.util.EnumMap;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

/** Process-owned so failed sessions and disposed worlds do not erase measurements. */
public final class PerformanceRegistry {
    public static final PerformanceRegistry shared = new PerformanceRegistry();
    public static final class Metric {
        private final LongAdder count = new LongAdder();
        private final LongAdder total = new LongAdder();
        private final LongAccumulator maximum = new LongAccumulator(Long::max, 0);
        private final LongAdder[] buckets = new LongAdder[64];
        private Metric() { for (int i = 0; i < buckets.length; i++) buckets[i] = new LongAdder(); }
        public void record(long nanos) {
            if (nanos < 0) return;
            count.increment();
            total.add(nanos);
            maximum.accumulate(nanos);
            buckets[Math.min(63, nanos == 0 ? 0 : 64 - Long.numberOfLeadingZeros(nanos))].increment();
        }
        public long count() { return count.sum(); }
        public long totalNanos() { return total.sum(); }
        public long maximumNanos() { return maximum.get(); }
        PerformanceSnapshot.Metric snapshot() {
            return new PerformanceSnapshot.Metric(count(), totalNanos(), maximumNanos(),
                java.util.Arrays.stream(buckets).map(LongAdder::sum).toList());
        }
    }
    private volatile EnumMap<PerformanceStage, Metric> execution = metrics();
    private volatile EnumMap<PerformanceStage, Metric> queue = metrics();
    private volatile EnumMap<PerformanceStage, Metric> wall = metrics();
    private volatile EnumMap<PerformanceCounter, LongAdder> counters = counters();
    private final ArrayDeque<StartupTrace.Snapshot> traces = new ArrayDeque<>();
    private final ArrayDeque<PublicationReport> publications = new ArrayDeque<>();
    private final EnumMap<PerformanceGauge, Long> gauges = new EnumMap<>(PerformanceGauge.class);
    private final EnumMap<PerformanceGauge, Map<String, Long>> ownedGauges = new EnumMap<>(PerformanceGauge.class);
    public synchronized void gauge(PerformanceGauge gauge, long value) { gauges.put(gauge, value); }
    public synchronized void gauge(PerformanceGauge gauge, String owner, long value) {
        var values = ownedGauges.computeIfAbsent(gauge, ignored -> new java.util.HashMap<>());
        if (value == 0) values.remove(owner); else values.put(owner, value);
        gauges.put(gauge, values.values().stream().mapToLong(Long::longValue).sum());
    }
    public synchronized void retainPublication(PublicationReport report) {
        publications.removeIf(value -> value.mapId().equals(report.mapId()) && value.revision() == report.revision());
        if (publications.size() == 32) publications.removeFirst();
        publications.addLast(report);
    }
    public synchronized void navigationArtifactBytes(String mapId, long revision, long bytes) {
        var report = publications.stream().filter(value -> value.mapId().equals(mapId) && value.revision() == revision).findFirst();
        report.ifPresent(value -> retainPublication(value.withArtifactBytes(bytes)));
    }
    public synchronized void publicationCommitted(String mapId, long revision, long wallNanos) {
        var report = publications.stream().filter(value -> value.mapId().equals(mapId) && value.revision() == revision).findFirst();
        report.ifPresent(value -> retainPublication(value.committed(wallNanos)));
    }
    private volatile boolean detailed = Boolean.getBoolean("veiled.performance.detailed");

    private static EnumMap<PerformanceStage, Metric> metrics() {
        var result = new EnumMap<PerformanceStage, Metric>(PerformanceStage.class);
        for (var stage : PerformanceStage.values()) result.put(stage, new Metric());
        return result;
    }
    private static EnumMap<PerformanceCounter, LongAdder> counters() {
        var result = new EnumMap<PerformanceCounter, LongAdder>(PerformanceCounter.class);
        for (var counter : PerformanceCounter.values()) result.put(counter, new LongAdder());
        return result;
    }
    public void add(PerformanceCounter counter, long amount) { if (amount >= 0) counters.get(counter).add(amount); }
    public void record(PerformanceStage stage, long nanos) { execution.get(stage).record(nanos); }
    public void recordQueueWait(PerformanceStage stage, long nanos) { queue.get(stage).record(nanos); }
    public void recordWall(PerformanceStage stage, long nanos) { wall.get(stage).record(nanos); }
    public Metric metric(PerformanceStage stage) { return execution.get(stage); }
    public boolean detailed() { return detailed; }
    public void detailed(boolean value) { detailed = value; }
    synchronized void retain(StartupTrace.Snapshot trace) {
        if (traces.size() == 32) traces.removeFirst();
        traces.addLast(trace);
    }
    public synchronized void reset() {
        execution = metrics(); queue = metrics(); wall = metrics(); counters = counters(); traces.clear(); publications.clear(); gauges.clear(); ownedGauges.clear();
    }
    private static java.util.Map<PerformanceStage, PerformanceSnapshot.Metric> copy(EnumMap<PerformanceStage, Metric> source) {
        var result = new EnumMap<PerformanceStage, PerformanceSnapshot.Metric>(PerformanceStage.class);
        source.forEach((stage, metric) -> result.put(stage, metric.snapshot()));
        return result;
    }
    public synchronized PerformanceSnapshot snapshot() {
        long peakHeap = java.lang.management.ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getType() == java.lang.management.MemoryType.HEAP)
            .mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
        gauges.put(PerformanceGauge.PEAK_HEAP_BYTES, peakHeap);
        var counts = new EnumMap<PerformanceCounter, Long>(PerformanceCounter.class);
        counters.forEach((key, value) -> counts.put(key, value.sum()));
        return new PerformanceSnapshot(copy(execution), copy(queue), copy(wall), List.copyOf(traces), counts,
            List.copyOf(publications), Map.copyOf(gauges));
    }
}
