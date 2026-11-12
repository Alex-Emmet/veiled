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
    // These accumulators belong to the process exporter, not the resettable command view.
    private final EnumMap<PerformanceStage, WindowAccumulator> executionWindows = windows();
    private final EnumMap<PerformanceStage, WindowAccumulator> queueWindows = windows();
    private final EnumMap<PerformanceStage, WindowAccumulator> wallWindows = windows();
    private final EnumMap<PerformanceStage, WindowAccumulator> applyWindows = windows();
    private final EnumMap<PerformanceStage, WindowAccumulator> ageWindows = windows();
    private volatile EnumMap<PerformanceCounter, LongAdder> counters = counters();
    private final EnumMap<PerformanceCounter, CounterWindow> exportCounters = counterWindows();
    private final ArrayDeque<StartupTrace.Snapshot> traces = new ArrayDeque<>();
    private final ArrayDeque<PublicationReport> publications = new ArrayDeque<>();
    private final ArrayDeque<StartupTrace.Snapshot> completedStartups = new ArrayDeque<>();
    private final ArrayDeque<PublicationReport> completedPublications = new ArrayDeque<>();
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
        report.ifPresent(value -> {
            var committed = value.committed(wallNanos);
            retainPublication(committed);
            if (!value.committed()) {
                if (completedPublications.size() == 32) add(PerformanceCounter.COMPLETED_OPERATION_EXPORT_LOST, 1);
                else completedPublications.addLast(committed);
            }
        });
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
    private static EnumMap<PerformanceStage, WindowAccumulator> windows() {
        var result = new EnumMap<PerformanceStage, WindowAccumulator>(PerformanceStage.class);
        for (var stage : PerformanceStage.values()) result.put(stage, new WindowAccumulator());
        return result;
    }
    private static EnumMap<PerformanceCounter, CounterWindow> counterWindows() {
        var result = new EnumMap<PerformanceCounter, CounterWindow>(PerformanceCounter.class);
        for (var counter : PerformanceCounter.values()) result.put(counter, new CounterWindow());
        return result;
    }
    public void add(PerformanceCounter counter, long amount) {
        if (amount < 0) return;
        counters.get(counter).add(amount);
        exportCounters.get(counter).add(amount);
    }
    public void record(PerformanceStage stage, long nanos) {
        execution.get(stage).record(nanos);
        executionWindows.get(stage).record(nanos);
    }
    public void recordQueueWait(PerformanceStage stage, long nanos) {
        queue.get(stage).record(nanos);
        queueWindows.get(stage).record(nanos);
    }
    public void recordWall(PerformanceStage stage, long nanos) {
        wall.get(stage).record(nanos);
        wallWindows.get(stage).record(nanos);
    }

    public void recordApplyWait(PerformanceStage stage, long nanos) { applyWindows.get(stage).record(nanos); }
    public void recordResultAge(PerformanceStage stage, long nanos) { ageWindows.get(stage).record(nanos); }

    public record Windows(Map<PerformanceStage, PerformanceSnapshot.Metric> execution,
                          Map<PerformanceStage, PerformanceSnapshot.Metric> queueWait,
                           Map<PerformanceStage, PerformanceSnapshot.Metric> wall,
                           Map<PerformanceStage, PerformanceSnapshot.Metric> applyWait,
                           Map<PerformanceStage, PerformanceSnapshot.Metric> resultAge,
                          Map<PerformanceCounter, Long> counters, Map<PerformanceGauge, Long> gauges,
                          long sampledUnixMillis) {
        public Windows {
            execution = Map.copyOf(execution);
            queueWait = Map.copyOf(queueWait);
            wall = Map.copyOf(wall);
            applyWait = Map.copyOf(applyWait);
            resultAge = Map.copyOf(resultAge);
            counters = Map.copyOf(counters);
            gauges = Map.copyOf(gauges);
        }
    }

    /** Only the process exporter should drain these windows. */
    public synchronized Windows drainWindows() {
        samplePeakHeap();
        var counts = new EnumMap<PerformanceCounter, Long>(PerformanceCounter.class);
        exportCounters.forEach((counter, window) -> counts.put(counter, window.drain()));
        return new Windows(drain(executionWindows), drain(queueWindows), drain(wallWindows), drain(applyWindows), drain(ageWindows), counts, gauges,
            System.currentTimeMillis());
    }

    private static Map<PerformanceStage, PerformanceSnapshot.Metric> drain(
            EnumMap<PerformanceStage, WindowAccumulator> source) {
        var result = new EnumMap<PerformanceStage, PerformanceSnapshot.Metric>(PerformanceStage.class);
        source.forEach((stage, window) -> result.put(stage, window.drain()));
        return result;
    }
    public Metric metric(PerformanceStage stage) { return execution.get(stage); }
    public boolean detailed() { return detailed; }
    public void detailed(boolean value) { detailed = value; }
    synchronized void retain(StartupTrace.Snapshot trace) {
        if (traces.size() == 32) traces.removeFirst();
        traces.addLast(trace);
        if (completedStartups.size() == 32) add(PerformanceCounter.COMPLETED_OPERATION_EXPORT_LOST, 1);
        else completedStartups.addLast(trace);
    }
    public record CompletedOperations(List<StartupTrace.Snapshot> startups, List<PublicationReport> publications) {}
    public synchronized CompletedOperations drainCompletedOperations() {
        var result = new CompletedOperations(List.copyOf(completedStartups), List.copyOf(completedPublications));
        completedStartups.clear(); completedPublications.clear();
        return result;
    }
    public synchronized void reset() {
        execution = metrics(); queue = metrics(); wall = metrics(); counters = counters(); traces.clear(); publications.clear();
    }
    private static java.util.Map<PerformanceStage, PerformanceSnapshot.Metric> copy(EnumMap<PerformanceStage, Metric> source) {
        var result = new EnumMap<PerformanceStage, PerformanceSnapshot.Metric>(PerformanceStage.class);
        source.forEach((stage, metric) -> result.put(stage, metric.snapshot()));
        return result;
    }
    public synchronized PerformanceSnapshot snapshot() {
        samplePeakHeap();
        var counts = new EnumMap<PerformanceCounter, Long>(PerformanceCounter.class);
        counters.forEach((key, value) -> counts.put(key, value.sum()));
        return new PerformanceSnapshot(copy(execution), copy(queue), copy(wall), List.copyOf(traces), counts,
            List.copyOf(publications), Map.copyOf(gauges));
    }
    private void samplePeakHeap() {
        long peakHeap = java.lang.management.ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getType() == java.lang.management.MemoryType.HEAP)
            .mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
        gauges.put(PerformanceGauge.PEAK_HEAP_BYTES, peakHeap);
    }
}
