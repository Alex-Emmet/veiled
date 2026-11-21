package net.methanium.veiled.telemetry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TelemetryCollectorFairnessTest {
    @Test void urgentTrafficLeavesACollectorAndRoutineOpportunityEveryTurn() throws Exception {
        var queue = new TelemetryMailbox(4);
        var captured = new ArrayList<DeliveryPriority>();
        var collected = new AtomicInteger();
        var maintenance = new AtomicInteger();
        assertTrue(queue.offer(incident("UI_OPEN")).accepted());
        assertTrue(queue.offer(incident("CLIENT_CRASH")).accepted());
        for (int turn = 0; turn < 4; turn++) {
            TelemetryRuntime.collectorTurn(queue, entry -> {
                var priority = entry.record().priority();
                captured.add(priority);
                if (priority == DeliveryPriority.ERROR) assertTrue(queue.offer(incident("UI_OPEN")).accepted());
            }, () -> {
                collected.incrementAndGet();
                assertTrue(queue.offer(window()).accepted());
            }, maintenance::incrementAndGet, () -> fail("An active turn entered the idle wait"));
        }
        assertEquals(List.of(DeliveryPriority.TERMINAL, DeliveryPriority.ROUTINE,
            DeliveryPriority.ERROR, DeliveryPriority.ROUTINE, DeliveryPriority.ERROR, DeliveryPriority.ROUTINE,
            DeliveryPriority.ERROR, DeliveryPriority.ROUTINE), captured);
        assertEquals(4, collected.get());
        assertEquals(4, maintenance.get());
    }

    @Test void sealingDuringUrgentCaptureStillSettlesTheAdmittedRoutineRecord() throws Exception {
        var queue = new TelemetryMailbox(2);
        var urgent = incident("CLIENT_CRASH");
        var routine = window();
        assertTrue(queue.offer(urgent).accepted());
        assertTrue(queue.offer(routine).accepted());
        var captured = new ArrayList<TelemetryMailbox.Entry>();
        TelemetryRuntime.collectorTurn(queue, entry -> {
            captured.add(entry);
            if (entry == urgent) queue.seal();
            assertTrue(entry.receipt().completion().complete(true));
        }, () -> fail("A sealed collector started new work"),
            () -> fail("A sealed collector started maintenance"), () -> fail("A sealed collector waited"));
        assertEquals(List.of(urgent, routine), captured);
        assertTrue(queue.empty());
        assertTrue(urgent.receipt().completion().join());
        assertTrue(routine.receipt().completion().join());
    }

    private static TelemetryMailbox.Entry incident(String failurePoint) {
        return new TelemetryMailbox.Entry(new TelemetryIncident(UUID.randomUUID(), 1, "client.error",
            TelemetryIncident.Level.ERROR, Map.of("failure_point", failurePoint), List.of(), null),
            new TelemetryRuntime.PersistenceReceipt(new CompletableFuture<>()));
    }

    private static TelemetryMailbox.Entry window() {
        return new TelemetryMailbox.Entry(TelemetryObservation.info("process.health", Map.of()),
            new TelemetryRuntime.PersistenceReceipt(new CompletableFuture<>()));
    }
}
