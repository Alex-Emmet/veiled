package net.methanium.veiled.infrastructure.acoustic.access;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PortalRepairQueueTest {
    @Test void successfulNotificationsCoalesceAndFailedPairsRemainRetryable() {
        var queue = new PortalRepairQueue<>(List.of("door", "trapdoor", "gate"));
        queue.changed("door");
        queue.changed("door");
        queue.changed("gate");
        var attempted = new ArrayList<String>();
        assertEquals(2, queue.advance(2, 0, unit -> {
            attempted.add(unit);
            return !unit.equals("door");
        }));
        assertEquals(List.of("door", "gate"), attempted);
        assertEquals(1, queue.pending());
        assertEquals(1, queue.advance(1, 0, unit -> true));
        assertEquals(0, queue.pending());
    }

    @Test void unchangedTicksAuditOnlyTheirAllowanceAsTheMapGrows() {
        var units = java.util.stream.IntStream.range(0, 10_000).boxed().toList();
        var queue = new PortalRepairQueue<>(units);
        var observed = new java.util.HashSet<Integer>();
        for (int tick = 0; tick < 2500; tick++) {
            assertEquals(4, queue.advance(32, 4, unit -> {
                observed.add(unit);
                return true;
            }));
        }
        assertEquals(10_000, observed.size());
        queue.changedAll();
        assertEquals(32, queue.advance(32, 4, unit -> true));
        assertEquals(9968, queue.pending());
    }

    @Test void unloadingAndReleaseDiscardPendingObservations() {
        var queue = new PortalRepairQueue<>(List.of("door", "gate"));
        queue.changedAll();
        queue.unavailable("door");
        var attempted = new ArrayList<String>();
        queue.advance(32, 0, unit -> { attempted.add(unit); return true; });
        assertEquals(List.of("gate"), attempted);
        queue.changed("door");
        queue.clear();
        assertEquals(0, queue.advance(32, 0, unit -> fail("Released work ran")));
    }
}
