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
    private volatile EnumMap<PerformanceStage, Metric> execution = initialized(PerformanceStage.class, Metric::new);
    private volatile EnumMap<PerformanceStage, Metric> queue = initialized(PerformanceStage.class, Metric::new);
    private volatile EnumMap<PerformanceStage, Metric> wall = initialized(PerformanceStage.class, Metric::new);
    // These accumulators belong to the process exporter, not the resettable command view.
    private final EnumMap<PerformanceStage, WindowAccumulator> executionWindows = initialized(PerformanceStage.class, WindowAccumulator::new);
    private final EnumMap<PerformanceStage, WindowAccumulator> queueWindows = initialized(PerformanceStage.class, WindowAccumulator::new);
    private final EnumMap<PerformanceStage, WindowAccumulator> wallWindows = initialized(PerformanceStage.class, WindowAccumulator::new);
    private final EnumMap<PerformanceStage, WindowAccumulator> applyWindows = initialized(PerformanceStage.class, WindowAccumulator::new);
    private final EnumMap<PerformanceStage, WindowAccumulator> ageWindows = initialized(PerformanceStage.class, WindowAccumulator::new);
    private volatile EnumMap<PerformanceCounter, LongAdder> counters = initialized(PerformanceCounter.class, LongAdder::new);
    private final EnumMap<PerformanceCounter, CounterWindow> exportCounters = initialized(PerformanceCounter.class, CounterWindow::new);
    private final ArrayDeque<StartupTrace.Snapshot> traces = new ArrayDeque<>();
    private final ArrayDeque<PublicationReport> publications = new ArrayDeque<>();
    private final ArrayDeque<StartupTrace.Snapshot> completedStartups = new ArrayDeque<>();
    private final ArrayDeque<CompletedPublication> completedPublications = new ArrayDeque<>();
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
    public record CompletedPublication(PublicationReport report, long revision, long startedUnixMillis, long durationNanos,
            ObservedOperationIdentity identity, StartupOutcome outcome) { }

    public synchronized void publicationFinished(String mapId, long revision, long startedUnixMillis, long wallNanos,
            ObservedOperationIdentity identity, StartupOutcome outcome) {
        var report = publications.stream().filter(value -> value.mapId().equals(mapId) && value.revision() == revision).findFirst().orElse(null);
        if (report != null && outcome == StartupOutcome.COMPLETED) {
            report = report.committed(wallNanos);
            retainPublication(report);
        }
        if (completedPublications.size() == 32) add(PerformanceCounter.COMPLETED_OPERATION_EXPORT_LOST, 1);
        else completedPublications.addLast(new CompletedPublication(report, revision, startedUnixMillis, wallNanos, identity, outcome));
    }
    private volatile boolean detailed = Boolean.getBoolean("veiled.performance.detailed");

    private static <E extends Enum<E>, V> EnumMap<E, V> initialized(Class<E> type, java.util.function.Supplier<V> factory) {
        var result = new EnumMap<E, V>(type);
        for (var key : type.getEnumConstants()) result.put(key, factory.get());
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
    public record CompletedOperations(List<StartupTrace.Snapshot> startups, List<CompletedPublication> publications) {}
    public synchronized CompletedOperations drainCompletedOperations() {
        var result = new CompletedOperations(List.copyOf(completedStartups), List.copyOf(completedPublications));
        completedStartups.clear(); completedPublications.clear();
        return result;
    }
    public synchronized void reset() {
        execution = initialized(PerformanceStage.class, Metric::new); queue = initialized(PerformanceStage.class, Metric::new); wall = initialized(PerformanceStage.class, Metric::new); counters = initialized(PerformanceCounter.class, LongAdder::new); traces.clear(); publications.clear();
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
