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
            assertEquals(2, tracker.bootstrap(2));
            var before = tracker.synchronizePending();
            changes.clear();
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
        changes.clear();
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

    @Test void emptyCoordinatesConsumeAllowanceAndEndpointsDoNotWrap() {
        try (var tracker = new AcousticChunkMembership<>(Integer.MAX_VALUE - 1, Integer.MAX_VALUE - 1,
                Integer.MAX_VALUE, Integer.MAX_VALUE, (x, z) -> null, ignored -> {})) {
            assertEquals(AcousticChunkMembership.Status.UNKNOWN, tracker.status(ChunkPos.pack(Integer.MAX_VALUE, Integer.MAX_VALUE)));
            assertEquals(2, tracker.bootstrap(2));
            assertEquals(AcousticChunkMembership.Status.UNAVAILABLE, tracker.status(ChunkPos.pack(Integer.MAX_VALUE - 1, Integer.MAX_VALUE - 1)));
            assertEquals(AcousticChunkMembership.Status.UNKNOWN, tracker.status(ChunkPos.pack(Integer.MAX_VALUE, Integer.MAX_VALUE)));
            assertEquals(2, tracker.probes());
            assertFalse(tracker.bootstrapComplete());
            assertEquals(2, tracker.bootstrap(2));
            assertTrue(tracker.bootstrapComplete());
            assertEquals(0, tracker.bootstrap(2));
        }
    }

    @Test void unloadBeforeDiscoveryCannotBeUndoneByTheCursor() {
        Object chunk = new Object();
        try (var tracker = new AcousticChunkMembership<>(0, 0, 0, 0, (x, z) -> chunk, ignored -> {})) {
            tracker.unavailable(0, 0, chunk);
            tracker.bootstrap(1);
            assertTrue(tracker.synchronizePending().loaded().isEmpty());
            tracker.mayBeAvailable(0, 0, chunk, true);
            assertEquals(Set.of(ChunkPos.pack(0, 0)), tracker.synchronizePending().loaded());
        }
    }

    @Test void pendingReconciliationRotatesWithinItsAllowance() {
        var available = new HashMap<Long, Object>();
        try (var tracker = new AcousticChunkMembership<>(0, 0, 2, 0,
                (x, z) -> available.get(ChunkPos.pack(x, z)), ignored -> {})) {
            for (int x = 0; x < 3; x++) {
                Object chunk = new Object();
                available.put(ChunkPos.pack(x, 0), chunk);
                tracker.mayBeAvailable(x, 0, chunk, false);
            }
            assertEquals(1, tracker.synchronizePending(1).loaded().size());
            assertEquals(1, tracker.probes());
            assertEquals(2, tracker.synchronizePending(1).loaded().size());
            assertEquals(3, tracker.synchronizePending(1).loaded().size());
        }
    }

    @Test void backgroundDiscoveryReusesMembershipVerifiedDuringAdmission() {
        Object required = new Object();
        long key = ChunkPos.pack(0, 0);
        try (var tracker = new AcousticChunkMembership<>(0, 0, 1, 0, (x, z) -> x == 0 ? required : null, ignored -> {})) {
            tracker.mayBeAvailable(0, 0, required, false);
            tracker.discoverRequired(key);

            assertEquals(1, tracker.bootstrap(1));
            assertEquals(Set.of(key), tracker.synchronizePending().loaded());
            assertEquals(1, tracker.probes());
            assertEquals(1, tracker.bootstrap(1));
            assertEquals(2, tracker.probes());
        }
    }

    @Test void retirementStopsDiscoveryAndEventAdoption() {
        Object chunk = new Object();
        var tracker = new AcousticChunkMembership<>(0, 0, 2, 0, (x, z) -> chunk, ignored -> {});
        tracker.close();
        assertEquals(0, tracker.bootstrap(64));
        tracker.mayBeAvailable(0, 0, chunk, true);
        assertTrue(tracker.synchronizePending().loaded().isEmpty());
        assertEquals(0, tracker.probes());
    }
}
