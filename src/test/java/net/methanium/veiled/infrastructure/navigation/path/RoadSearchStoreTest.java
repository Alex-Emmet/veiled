package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class RoadSearchStoreTest {
    @Test
    void commitsASpilledFrontierOf512MarkersInBatches() throws IOException {
        var commits = PerformanceRegistry.shared.metric(PerformanceStage.NAVIGATION_SCRATCH_COMMIT);
        long before = commits.count();
        try (var store = new RoadSearchStore(40_000, 80_000, 0)) {
            for (int i = 0; i < 512; i++) {
                var point = new UUID(0, i);
                assertEquals(RoadSearchStore.Admission.ACCEPTED, store.improve(point, label(i, 0, point)));
                finishMaintenance(store);
            }
            for (int i = 0; i < 512; i++) assertEquals(new UUID(0, i), store.pollBest().point());
            assertNull(store.pollBest());
        }
        assertEquals(4L, commits.count() - before);
    }

    @Test
    void keepsASmallSearchInMemory() throws IOException {
        var commits = PerformanceRegistry.shared.metric(PerformanceStage.NAVIGATION_SCRATCH_COMMIT);
        long before = commits.count();
        try (var store = new RoadSearchStore()) {
            assertNull(store.label(new UUID(0, 1)));
            for (int i = 0; i < 512; i++) store.improve(new UUID(0, i), label(i, 0, new UUID(0, i)));
            for (int i = 0; i < 512; i++) assertEquals(new UUID(0, i), store.pollBest().point());
            assertFalse(store.spilled());
        }
        assertEquals(before, commits.count());
    }

    @Test
    void spillsAnOverflowingSearchInTheSameOrder() throws IOException {
        try (var resident = new RoadSearchStore(); var spilling = new RoadSearchStore(40_000, 80_000, 8 * RoadSearchStore.LABEL_BYTES)) {
            for (var store : List.of(resident, spilling)) {
                for (int i = 0; i < 64; i++) {
                    var point = new UUID(i % 3 - 1, i);
                    store.improve(point, new RoadSearchStore.RoadLabel(new AttachmentScore(i % 7 + 1, i % 2, new UUID(0, i % 5)),
                        null, null, null, 0, i % 7 + 1 + i % 4, i % 3 == 0));
                    finishMaintenance(store);
                    if (i % 4 == 0) {
                        store.improve(point, label(0, 0, point));
                        finishMaintenance(store);
                    }
                }
            }
            assertFalse(resident.spilled());
            assertTrue(spilling.spilled());
            var expected = new ArrayList<RoadSearchStore.RoadVisit>();
            for (var visit = resident.pollBest(); visit != null; visit = resident.pollBest()) expected.add(visit);
            var actual = new ArrayList<RoadSearchStore.RoadVisit>();
            for (var visit = spilling.pollBest(); visit != null; visit = spilling.pollBest()) actual.add(visit);
            assertEquals(expected, actual);
        }
    }

    @Test
    void persistsGenerationsAndKeepsConnectorThenUuidOrdering() throws IOException {
        for (var spilled : new boolean[] {false, true}) persistsGenerations(spilled);
    }

    private static void persistsGenerations(boolean spilled) throws IOException {
        var first = new UUID(0, 1);
        var second = new UUID(0, 2);
        try (var store = spilled ? new RoadSearchStore(40_000, 80_000, 0) : new RoadSearchStore()) {
            assertEquals(RoadSearchStore.Admission.ACCEPTED, store.improve(first, label(8, 2, first)));
            if (spilled) {
                assertFalse(store.advanceMaintenance(new PathWork(1)));
                assertFalse(store.spilled());
                assertEquals(1, store.label(first).generation());
                finishMaintenance(store);
            }
            assertEquals(RoadSearchStore.Admission.ACCEPTED, store.improve(first, label(4, 1, first)));
            assertEquals(RoadSearchStore.Admission.UNCHANGED, store.improve(first, label(5, 1, first)));
            assertEquals(2, store.label(first).generation());
            assertEquals(RoadSearchStore.Admission.ACCEPTED, store.improve(second, label(4, 1, second)));
            var best = store.pollBest();
            assertEquals(first, best.point());
            assertEquals(best.generation(), best.label().generation());
            assertEquals(second, store.pollBest().point());
            var stale = store.pollBest();
            assertEquals(first, stale.point());
            assertNotEquals(stale.generation(), stale.label().generation());
            assertNull(store.pollBest());
        }
    }

    @Test
    void roundTripsDirectedPassageOriginInTheSpilledLabel() throws IOException {
        var from = new UUID(0, 1);
        var to = new UUID(0, 2);
        var origin = new PassageOrigin(3, from, new UUID(0, 4), to, null);
        var passage = new PathPassage(false, 3, Vec3.ZERO, new Vec3(1, 0, 0), 1, 1, 1, true, 0, origin);
        try (var store = new RoadSearchStore(40_000, 80_000, 0)) {
            var label = new RoadSearchStore.RoadLabel(new AttachmentScore(1, 0, to), null, from, passage, 0, 1, false);
            assertEquals(RoadSearchStore.Admission.ACCEPTED, store.improve(to, label));
            finishMaintenance(store);
            assertEquals(passage, store.label(to).connection());
        }
    }

    private static void finishMaintenance(RoadSearchStore store) throws IOException {
        while (!store.advanceMaintenance(new PathWork(1))) {}
    }

    private static RoadSearchStore.RoadLabel label(double total, double connector, UUID point) {
        return new RoadSearchStore.RoadLabel(new AttachmentScore(total, connector, point), null, null, null, 0, total, false);
    }
}
