package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathfinder;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class PortalRuntimeTest {
    @Test void faceAndMediumChangesInvalidateDayPathsButLeavePublishedNightPathsIntact() {
        var cells = AcousticTestGrid.line(2, AcousticCellType.AIR);
        var pos = new BlockPos(1, 0, 0);
        cells.set(cells.index(pos), AcousticCellType.PORTAL);
        var portal = new PortalDescriptor(pos, PortalKind.TRAPDOOR, net.minecraft.core.Direction.DOWN, AcousticMedium.AIR);
        var topology = AcousticTestGrid.topology(cells, java.util.List.of(portal));
        var rooms = topology.nightRooms();
        PortalRuntimeState[] state = {new PortalRuntimeState(true, FaceMask.blocking(net.minecraft.core.Direction.DOWN), AcousticMedium.AIR)};
        var tracker = new PortalStateTracker(topology.portals(), ignored -> state[0]);
        var pathfinder = new AcousticPathfinder(topology, tracker);
        var source = new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR);
        var target = new BlockPos(2, 0, 0);
        tracker.tick();
        assertEquals(2, pathfinder.search(source, AcousticMode.DAY).costAt(target));
        long revision = tracker.revision();
        state[0] = new PortalRuntimeState(true, FaceMask.blocking(net.minecraft.core.Direction.EAST), AcousticMedium.AIR);
        tracker.markDirty(pos);
        tracker.tick();
        assertEquals(revision + 1, tracker.revision());
        assertEquals(AcousticConstants.IMPASSABLE, pathfinder.search(source, AcousticMode.DAY).costAt(target));
        assertEquals(2, pathfinder.search(source, AcousticMode.NIGHT).costAt(target));
        assertEquals(2, pathfinder.trace(source, new AcousticLocation(target, AcousticMedium.AIR), AcousticMode.NIGHT).cost());
        state[0] = new PortalRuntimeState(true, FaceMask.blocking(net.minecraft.core.Direction.DOWN), AcousticMedium.WATER);
        tracker.markDirty(pos);
        tracker.tick();
        assertEquals(revision + 2, tracker.revision());
        assertEquals(AcousticConstants.IMPASSABLE, pathfinder.search(source, AcousticMode.DAY).costAt(target));
        state[0] = PortalRuntimeState.invalid();
        tracker.markDirty(pos);
        tracker.tick();
        assertEquals(AcousticConstants.IMPASSABLE, pathfinder.search(source, AcousticMode.DAY).costAt(target));
        tracker.tick();
        assertEquals(revision + 3, tracker.revision());
        assertSame(rooms, topology.nightRooms());
    }

    @Test void doorChangesInvalidateVoiceButNeverNightTopology() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        var door = new BlockPos(1, 0, 0);
        var listener = new BlockPos(2, 0, 0);
        cells.set(cells.index(door), AcousticCellType.PORTAL);
        var topology = AcousticTestGrid.topology(cells);
        var rooms = topology.nightRooms();
        boolean[] open = {true};
        var tracker = new PortalStateTracker(topology.portals(), ignored -> new PortalRuntimeState(true, open[0] ? FaceMask.NONE : FaceMask.ALL, AcousticMedium.AIR));
        var pathfinder = new AcousticPathfinder(topology, tracker);
        var source = new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR);
        tracker.tick();
        assertEquals(7, pathfinder.search(source, AcousticMode.DAY).costAt(listener));
        long before = tracker.revision();
        open[0] = false;
        tracker.markDirty(door);
        tracker.tick();
        assertTrue(tracker.revision() > before);
        assertEquals(AcousticConstants.IMPASSABLE, pathfinder.search(source, AcousticMode.DAY).costAt(listener));
        before = tracker.revision();
        open[0] = true;
        tracker.markDirty(door);
        tracker.tick();
        assertTrue(tracker.revision() > before);
        assertEquals(7, pathfinder.search(source, AcousticMode.DAY).costAt(listener));
        assertSame(rooms, topology.nightRooms());
        before = tracker.revision();
        tracker.tick();
        assertEquals(before, tracker.revision());
    }

    @Test void dirtyPortalBurstKeepsTheOverlayPendingUntilTheSliceCompletes() {
        var descriptors = java.util.stream.IntStream.range(0, 80).mapToObj(index ->
            new PortalDescriptor(new BlockPos(index * 2, 0, 0), PortalKind.FENCE_GATE,
                net.minecraft.core.Direction.EAST, AcousticMedium.AIR)).toList();
        var reads = new java.util.ArrayList<BlockPos>();
        var open = new java.util.concurrent.atomic.AtomicBoolean(true);
        var tracker = new PortalStateTracker(descriptors, portal -> {
            reads.add(portal.position());
            return open.get() ? new PortalRuntimeState(true, FaceMask.NONE, AcousticMedium.AIR) : PortalRuntimeState.invalid();
        });
        tracker.updateDirty();
        reads.clear();
        var previous = tracker.snapshot();
        open.set(false);

        for (var portal : descriptors) tracker.markDirty(portal.position());
        for (var portal : descriptors) tracker.markDirty(portal.position());
        tracker.tick();

        assertEquals(64, reads.size());
        assertFalse(tracker.stateAt(descriptors.getLast().position()).valid());
        assertThrows(IllegalStateException.class, tracker::snapshot);

        tracker.tick();
        var last = descriptors.getLast().position();
        assertFalse(tracker.stateAt(last).valid());
        assertEquals(0, tracker.snapshot().size());
        assertEquals(descriptors.size(), previous.size());
        assertTrue(previous.stateAt(last.asLong()).valid());
    }

    @Test void urgentChangesPrecedeBoundedReconciliationAndFallbackRecoversMissedEvents() {
        int size = 1_400;
        var portals = java.util.stream.IntStream.range(0, size).mapToObj(index ->
            new PortalDescriptor(new BlockPos(index * 2, 0, 0), PortalKind.DOOR,
                net.minecraft.core.Direction.EAST, AcousticMedium.AIR)).toList();
        var read = new java.util.ArrayList<BlockPos>();
        var closed = new java.util.HashSet<BlockPos>();
        var tracker = new PortalStateTracker(portals, portal -> {
            read.add(portal.position());
            return new PortalRuntimeState(true, closed.contains(portal.position()) ? FaceMask.ALL : FaceMask.NONE, AcousticMedium.AIR);
        });
        tracker.updateDirty();
        read.clear();

        var urgent = portals.getLast().position();
        var missed = portals.get(size - 2).position();
        closed.add(urgent);
        closed.add(missed);
        tracker.markDirty(urgent);
        tracker.tick();
        assertEquals(urgent, read.getFirst());
        assertTrue(read.size() < size);
        assertEquals(FaceMask.ALL, tracker.stateAt(urgent).blockedFaces());
        assertEquals(FaceMask.NONE, tracker.stateAt(missed).blockedFaces());

        for (int i = 0; i < size; i++) {
            read.clear();
            tracker.tick();
            assertTrue(read.size() <= 64);
            if (tracker.stateAt(missed).blockedFaces().equals(FaceMask.ALL)) return;
        }
        fail("Periodic reconciliation did not recover the missed portal change");
    }
}
