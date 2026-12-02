package net.methanium.veiled.debug.performance;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PerformanceExportTest {
    @Test void applicationWaitAndResultAgeStaySeparateFromWorkerQueueWait() {
        var registry = new PerformanceRegistry();
        var stage = PerformanceStage.CLIENT_PUBLIC_VIEW_APPLY;
        registry.recordQueueWait(stage, 2);
        registry.recordApplyWait(stage, 5);
        registry.recordResultAge(stage, 11);
        registry.reset();
        var window = registry.drainWindows();
        assertEquals(2, window.queueWait().get(stage).totalNanos());
        assertEquals(5, window.applyWait().get(stage).totalNanos());
        assertEquals(11, window.resultAge().get(stage).totalNanos());
        assertEquals(0, registry.drainWindows().applyWait().get(stage).count());
    }
    @Test void commandResetPreservesExporterCountersAndLiveGaugeOwners() {
        var registry = new PerformanceRegistry();
        var counter = PerformanceCounter.values()[0];
        var gauge = PerformanceGauge.values()[0];
        registry.add(counter, 7);
        registry.gauge(gauge, "first", 3);
        registry.gauge(gauge, "second", 5);
        registry.reset();
        assertEquals(0L, registry.snapshot().counters().get(counter));
        assertEquals(7L, registry.drainWindows().counters().get(counter));
        registry.gauge(gauge, "first", 0);
        assertEquals(5L, registry.drainWindows().gauges().get(gauge));
        assertEquals(0L, registry.drainWindows().counters().get(counter));
    }

    @Test void concurrentCounterDrainsLoseNoIncrements() throws InterruptedException {
        var window = new CounterWindow();
        var writers = new ArrayList<Thread>();
        for (int i = 0; i < 4; i++) writers.add(Thread.ofPlatform().start(() -> {
            for (int j = 0; j < 10_000; j++) window.add(1);
        }));
        long total = 0;
        while (writers.stream().anyMatch(Thread::isAlive)) total += window.drain();
        for (var writer : writers) writer.join();
        total += window.drain();
        assertEquals(40_000, total);
    }
}
