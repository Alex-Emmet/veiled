package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RoadSearchStoreTest {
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

    private static RoadSearchStore.RoadLabel label(double total, double connector, UUID point) {
        return new RoadSearchStore.RoadLabel(new AttachmentScore(total, connector, point), null, null, null, 0);
    }
}
