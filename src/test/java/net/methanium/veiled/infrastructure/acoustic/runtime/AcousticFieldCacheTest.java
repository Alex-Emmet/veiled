package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AcousticFieldCacheTest {
    @Test void keepsCompletedWantedFieldsWhenOptionalRetentionCannotHoldAny() {
        var worker = new ArrayDeque<Runnable>();
        var cache = new AcousticFieldCache(AcousticSearchMode.ASYNCHRONOUS_INDEXED, worker::add, 0);
        var grid = AcousticTestGrid.line(80, AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(grid);
        var traversal = new IndexedAcousticTraversal(topology, new PortalStateTracker(List.of(), ignored -> PortalRuntimeState.invalid()));
        var wanted = java.util.stream.IntStream.range(0, 81).mapToObj(index ->
            cache.request(cache.key(new AcousticLocation(new BlockPos(index, 0, 0), AcousticMedium.AIR),
                AcousticMode.DAY, AcousticListeningProfile.PARTICIPANT, 0), traversal, Set.of())).toList();

        assertTrue(cache.plan(wanted, 0).isEmpty());
        assertFalse(worker.isEmpty());
        assertTrue(worker.size() < wanted.size());
        while (!worker.isEmpty()) worker.removeFirst().run();
        var partial = cache.plan(wanted, 0);
        assertFalse(partial.isEmpty());
        assertTrue(partial.size() < wanted.size());
        while (!worker.isEmpty()) worker.removeFirst().run();

        var fields = cache.plan(wanted, 0);
        assertEquals(wanted.size(), fields.size());
        assertTrue(worker.isEmpty());
        wanted.forEach(request -> assertEquals(0, cache.get(request.key()).costAt(request.key().source())));
        assertEquals(fields, cache.plan(wanted, 0));
        assertTrue(worker.isEmpty());

        cache.plan(List.of(), 0);
        wanted.forEach(request -> assertNull(cache.get(request.key())));
        assertTrue(cache.plan(wanted, 0).isEmpty());
        assertFalse(worker.isEmpty());
        cache.release();
        assertTrue(cache.workersFinished().isDone());
    }

    @Test void projectedPairsRequireCurrentListenerLocations() {
        var worker = new ArrayDeque<Runnable>();
        var cache = new AcousticFieldCache(AcousticSearchMode.ASYNCHRONOUS_INDEXED, worker::add, 0);
        var grid = AcousticTestGrid.line(40, AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(grid);
        var traversal = new IndexedAcousticTraversal(topology, new PortalStateTracker(List.of(), ignored -> PortalRuntimeState.invalid()));
        var key = cache.key(new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR),
            AcousticMode.DAY, AcousticListeningProfile.PARTICIPANT, 0);
        var oldListener = List.of(cache.request(key, traversal, Set.of(new BlockPos(2, 0, 0))));
        var movedListener = List.of(cache.request(key, traversal, Set.of(new BlockPos(9, 0, 0))));
        var laterListener = List.of(cache.request(key, traversal, Set.of(new BlockPos(12, 0, 0))));

        assertTrue(cache.plan(oldListener, 0).isEmpty());
        worker.removeFirst().run();
        assertTrue(cache.plan(movedListener, 0).isEmpty());
        assertNull(cache.get(key));
        worker.removeFirst().run();
        var field = cache.plan(movedListener, 0).get(key);
        assertTrue(field.projected());
        assertEquals(9, field.costAt(new BlockPos(9, 0, 0)));
        assertTrue(worker.isEmpty());

        assertTrue(cache.plan(laterListener, 0).isEmpty());
        assertNull(cache.get(key));
        worker.removeFirst().run();
        assertEquals(12, cache.plan(laterListener, 0).get(key).costAt(new BlockPos(12, 0, 0)));
    }
}
