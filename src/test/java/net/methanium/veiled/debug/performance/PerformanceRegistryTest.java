package net.methanium.veiled.debug.performance;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PerformanceRegistryTest {
    @Test void concurrentRecordingAndSeparateTimingDomains() throws Exception {
        var registry = new PerformanceRegistry();
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) workers.submit(() -> {
                for (int j = 0; j < 1000; j++) registry.record(PerformanceStage.TEMPLATE_COPY, 100);
            });
        }
        registry.record(PerformanceStage.TEMPLATE_COPY, -1);
        registry.recordQueueWait(PerformanceStage.TEMPLATE_COPY, 1000);
        registry.recordWall(PerformanceStage.TEMPLATE_COPY, 2000);
        var snapshot = registry.snapshot();
        var metric = snapshot.execution().get(PerformanceStage.TEMPLATE_COPY);
        assertEquals(4000, metric.count());
        assertEquals(400000, metric.totalNanos());
        assertEquals(100, metric.maximumNanos());
        assertEquals(127, metric.percentile(.95));
        assertEquals(1000, snapshot.queueWait().get(PerformanceStage.TEMPLATE_COPY).totalNanos());
        registry.reset();
        assertEquals(4000, metric.count());
        assertEquals(0, registry.metric(PerformanceStage.TEMPLATE_COPY).count());
    }

    @Test void failedAndCompletedTracesAreBoundedAndImmutable() {
        var registry = new PerformanceRegistry();
        registry.detailed(true);
        for (int i = 0; i < 40; i++) {
            var trace = new StartupTrace(registry, java.util.UUID.randomUUID(), i, 8);
            trace.begin(PerformanceStage.RUNTIME_CREATE);
            trace.counter("requiredChunks", 12);
            trace.complete(i != 39);
            trace.complete();
        }
        var traces = registry.snapshot().startups();
        assertEquals(32, traces.size());
        assertEquals(8, traces.getFirst().mapRevision());
        assertFalse(traces.getLast().success());
        assertFalse(traces.getLast().spans().getFirst().success());
        assertEquals(12L, traces.getLast().counters().get("requiredChunks"));
        assertThrows(UnsupportedOperationException.class, () -> traces.clear());
    }
}
