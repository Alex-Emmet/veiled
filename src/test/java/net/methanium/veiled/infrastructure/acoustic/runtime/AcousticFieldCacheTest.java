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
    @Test void receiptsRetainUnrelatedMembershipAndRejectUnloadedFrontierChanges() {
        var cache = new AcousticFieldCache(AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run);
        var topology = AcousticTestGrid.topology(AcousticTestGrid.line(40, AcousticCellType.AIR));
        var portals = new PortalStateTracker(List.of(), ignored -> PortalRuntimeState.invalid());
        var loaded = ChunkMembershipSnapshot.EMPTY.with(0, true);
        var key = cache.key(new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR),
            AcousticMode.DAY, AcousticListeningProfile.PARTICIPANT, 0);
        var traversal = new IndexedAcousticTraversal(topology, portals, loaded);
        var first = cache.plan(List.of(cache.request(key, traversal, Set.of())), 0).get(key);

        cache.invalidate(false, false);
        loaded = loaded.with(net.minecraft.world.level.ChunkPos.pack(10, 0), true);
        traversal = new IndexedAcousticTraversal(topology, portals, loaded);
        assertSame(first, cache.plan(List.of(cache.request(key, traversal, Set.of())), 0).get(key));

        cache.invalidate(false, false);
        loaded = loaded.with(net.minecraft.world.level.ChunkPos.pack(1, 0), true);
        traversal = new IndexedAcousticTraversal(topology, portals, loaded);
        var expanded = cache.plan(List.of(cache.request(key, traversal, Set.of())), 0).get(key);
        assertNotSame(first, expanded);
        assertEquals(20, expanded.costAt(new BlockPos(20, 0, 0)));

        cache.invalidate(false, false);
        loaded = loaded.replace(0, true);
        traversal = new IndexedAcousticTraversal(topology, portals, loaded);
        assertNotSame(expanded, cache.plan(List.of(cache.request(key, traversal, Set.of())), 0).get(key));
        cache.release();
    }

    @Test void receiptsRejectOpeningABlockedPortal() {
        var cache = new AcousticFieldCache(AcousticSearchMode.SYNCHRONOUS_INDEXED, Runnable::run);
        var grid = AcousticTestGrid.line(4, AcousticCellType.AIR);
        var position = new BlockPos(2, 0, 0);
        AcousticTestGrid.set(grid, position, AcousticCellType.PORTAL);
        var topology = AcousticTestGrid.topology(grid);
        var state = new java.util.concurrent.atomic.AtomicReference<>(new PortalRuntimeState(true,
            net.methanium.veiled.infrastructure.acoustic.geometry.FaceMask.ALL, AcousticMedium.AIR));
        var portals = new PortalStateTracker(topology.portals(), ignored -> state.get());
        portals.updateDirty();
        var key = cache.key(new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR),
            AcousticMode.DAY, AcousticListeningProfile.PARTICIPANT, portals.revision());
        var traversal = new IndexedAcousticTraversal(topology, portals);
        var blocked = cache.plan(List.of(cache.request(key, traversal, Set.of())), portals.revision()).get(key);
        assertEquals(net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants.IMPASSABLE,
            blocked.costAt(new BlockPos(4, 0, 0)));

        cache.invalidate(false, false);
        state.set(new PortalRuntimeState(true,
            net.methanium.veiled.infrastructure.acoustic.geometry.FaceMask.NONE, AcousticMedium.AIR));
        portals.markDirty(position);
        portals.updateDirty();
        key = cache.key(new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR),
            AcousticMode.DAY, AcousticListeningProfile.PARTICIPANT, portals.revision());
        traversal = new IndexedAcousticTraversal(topology, portals);
        var opened = cache.plan(List.of(cache.request(key, traversal, Set.of())), portals.revision()).get(key);
        assertNotSame(blocked, opened);
        assertEquals(9, opened.costAt(new BlockPos(4, 0, 0)));
        cache.release();
    }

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

    @Test void workersCannotAdoptAnObsoleteMembershipReceiptAtTheSamePortalRevision() {
        var work = new ArrayDeque<Runnable>();
        var cache = new AcousticFieldCache(AcousticSearchMode.ASYNCHRONOUS_INDEXED, work::add);
        var topology = AcousticTestGrid.topology(AcousticTestGrid.line(40, AcousticCellType.AIR));
        var portals = new PortalStateTracker(List.of(), ignored -> PortalRuntimeState.invalid());
        var key = cache.key(new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR),
            AcousticMode.DAY, AcousticListeningProfile.PARTICIPANT, 0);
        var loaded = ChunkMembershipSnapshot.EMPTY.with(0, true);
        var before = new IndexedAcousticTraversal(topology, portals, loaded);
        assertTrue(cache.plan(List.of(cache.request(key, before, Set.of())), 0).isEmpty());

        var after = new IndexedAcousticTraversal(topology, portals,
            loaded.with(net.minecraft.world.level.ChunkPos.pack(1, 0), true));
        var requests = List.of(cache.request(key, after, Set.of()));
        assertTrue(cache.plan(requests, 0).isEmpty());
        while (!work.isEmpty()) work.removeFirst().run();
        assertTrue(cache.plan(requests, 0).isEmpty());
        while (!work.isEmpty()) work.removeFirst().run();
        assertEquals(20, cache.plan(requests, 0).get(key).costAt(new BlockPos(20, 0, 0)));
        cache.release();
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
