package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.UUID;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class RoadSearchStoreTest {
    @Test
    void commitsInBatchesAcrossAFrontierOf512Markers() throws IOException {
        var commits = PerformanceRegistry.shared.metric(PerformanceStage.NAVIGATION_SCRATCH_COMMIT);
        long before = commits.count();
        try (var store = new RoadSearchStore()) {
            for (int i = 0; i < 512; i++) {
                var point = new UUID(0, i);
                assertEquals(RoadSearchStore.Admission.ACCEPTED, store.improve(point, label(i, 0, point)));
            }
            for (int i = 0; i < 512; i++) assertEquals(new UUID(0, i), store.pollBest().point());
            assertNull(store.pollBest());
        }
        assertEquals(4L, commits.count() - before);
    }

    @Test
    void persistsGenerationsAndKeepsConnectorThenUuidOrdering() throws IOException {
        var first = new UUID(0, 1);
        var second = new UUID(0, 2);
        try (var store = new RoadSearchStore()) {
            assertEquals(RoadSearchStore.Admission.ACCEPTED, store.improve(first, label(8, 2, first)));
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
        try (var store = new RoadSearchStore()) {
            var label = new RoadSearchStore.RoadLabel(new AttachmentScore(1, 0, to), null, from, passage, 0, 1, false);
            assertEquals(RoadSearchStore.Admission.ACCEPTED, store.improve(to, label));
            assertEquals(passage, store.label(to).connection());
        }
    }

    private static RoadSearchStore.RoadLabel label(double total, double connector, UUID point) {
        return new RoadSearchStore.RoadLabel(new AttachmentScore(total, connector, point), null, null, null, 0, total, false);
    }
}
