package net.methanium.veiled.server.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.Submission;
import org.junit.jupiter.api.Test;

final class MatchPublicationAvailabilityTest {
    @Test
    void retiresACompletedProbeWhenTheSameMapSelectsANewPublication() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var current = new AtomicReference<>(first);
        var work = new ArrayList<Submission<WorldState>>();
        var availability = new MatchPublicationAvailability(id -> current.get(), check -> {
            var probe = new Submission<WorldState>(true, new CompletableFuture<>(), new CompletableFuture<>());
            work.add(probe);
            return probe;
        });

        assertEquals(WorldState.PENDING, availability.state("map", first, () -> WorldState.AVAILABLE));
        assertFalse(availability.advance(1, "map"));
        var stale = work.getFirst();
        stale.completion().complete(WorldState.AVAILABLE);
        assertFalse(availability.advance(1, "map"));
        assertEquals(WorldState.PENDING, availability.state("map", first, () -> WorldState.AVAILABLE));

        current.set(second);
        assertEquals(WorldState.PENDING, availability.state("map", second, () -> WorldState.UNAVAILABLE));
        stale.workerFinished().complete(null);
        assertFalse(availability.advance(1, "map"));
        assertEquals(WorldState.PENDING, availability.state("map", second, () -> WorldState.UNAVAILABLE));

        var selected = work.getLast();
        selected.completion().complete(WorldState.UNAVAILABLE);
        selected.workerFinished().complete(null);
        assertTrue(availability.advance(1, "map"));
        assertEquals(WorldState.UNAVAILABLE, availability.state("map", second, () -> WorldState.UNAVAILABLE));
    }
}
