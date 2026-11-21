package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Set;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AcousticChunkMembershipTest {
    @Test void bootstrapReusesSnapshotAndOnlyProbesPendingChunks() {
        long first = ChunkPos.pack(-1, 0);
        long second = ChunkPos.pack(0, 0);
        var available = new HashMap<Long, Object>();
        available.put(first, new Object());
        var changes = new ArrayList<Long>();
        try (var tracker = new AcousticChunkMembership<>(-1, 0, 0, 0,
                (x, z) -> available.get(ChunkPos.pack(x, z)), changes::add)) {
            tracker.bootstrap();
            var before = tracker.synchronizePending();
            assertEquals(Set.of(first), before.loaded());
            assertSame(before.loaded(), tracker.synchronizePending().loaded());
            assertEquals(2, tracker.probes());
            assertEquals(1, tracker.publications());

            var chunk = new Object();
            tracker.mayBeAvailable(1, 0, new Object(), false);
            tracker.mayBeAvailable(0, 0, chunk, false);
            tracker.mayBeAvailable(0, 0, chunk, false);
            assertSame(before.loaded(), tracker.synchronizePending().loaded());
            assertEquals(3, tracker.probes());
            assertTrue(changes.isEmpty());

            available.put(second, chunk);
            var after = tracker.synchronizePending();
            assertEquals(Set.of(first, second), after.loaded());
            assertEquals(before.generation() + 1, after.generation());
            assertEquals(Set.of(first), before.loaded());
            assertEquals(java.util.List.of(second), changes);
            assertEquals(2, tracker.publications());
            assertSame(after.loaded(), tracker.synchronizePending().loaded());
            assertEquals(4, tracker.probes());
        }
    }

    @Test void removalIsImmediateAndOnlyAnEligibleTransitionCanReadmitTheVisibleChunk() {
        Object chunk = new Object();
        var changes = new ArrayList<Long>();
        var tracker = new AcousticChunkMembership<>(0, 0, 0, 0, (x, z) -> chunk, changes::add);
        tracker.bootstrap();
        var before = tracker.synchronizePending();

        tracker.unavailable(0, 0, chunk);
        tracker.unavailable(0, 0, chunk);
        tracker.mayBeAvailable(0, 0, chunk, false);
        assertNull(tracker.observed(ChunkPos.pack(0, 0)));
        assertEquals(1, changes.size());
        assertTrue(tracker.synchronizePending().loaded().isEmpty());
        assertEquals(1, tracker.probes());

        tracker.mayBeAvailable(0, 0, chunk, true);
        var after = tracker.synchronizePending();
        assertEquals(before.generation() + 2, after.generation());
        assertNotNull(tracker.observed(ChunkPos.pack(0, 0)));

        tracker.close();
        tracker.mayBeAvailable(0, 0, chunk, true);
        tracker.unavailable(0, 0, chunk);
        assertTrue(tracker.synchronizePending().loaded().isEmpty());
        assertEquals(2, changes.size());
    }

    @Test void anOldNotificationCannotRemoveOrDisplaceAReplacement() {
        Object old = new Object(), replacement = new Object(), stale = new Object();
        var visible = new java.util.concurrent.atomic.AtomicReference<>(old);
        try (var tracker = new AcousticChunkMembership<>(0, 0, 0, 0, (x, z) -> visible.get(), ignored -> {})) {
            tracker.bootstrap();
            var initial = tracker.synchronizePending();

            tracker.mayBeAvailable(0, 0, replacement, false);
            tracker.mayBeAvailable(0, 0, stale, false);
            visible.set(replacement);
            var next = tracker.synchronizePending();
            assertEquals(initial.loaded(), next.loaded());
            assertEquals(initial.generation() + 1, next.generation());
            assertTrue(next.changed());

            tracker.unavailable(0, 0, old);
            tracker.unavailable(0, 0, stale);
            assertFalse(tracker.synchronizePending().changed());
            assertNotNull(tracker.observed(ChunkPos.pack(0, 0)));
        }
    }
    @Test void aPendingReplacementCannotReenterAfterAnUnloadNotification() {
        Object first = new Object(), second = new Object();
        var visible = new java.util.concurrent.atomic.AtomicReference<>(first);
        try (var tracker = new AcousticChunkMembership<>(0, 0, 0, 0, (x, z) -> visible.get(), ignored -> {})) {
            tracker.bootstrap();
            tracker.unavailable(0, 0, first);
            tracker.mayBeAvailable(0, 0, second, false);
            tracker.unavailable(0, 0, second);
            visible.set(second);

            tracker.mayBeAvailable(0, 0, second, false);
            assertTrue(tracker.synchronizePending().loaded().isEmpty());
            tracker.mayBeAvailable(0, 0, second, true);
            assertEquals(Set.of(ChunkPos.pack(0, 0)), tracker.synchronizePending().loaded());
        }
    }
}
