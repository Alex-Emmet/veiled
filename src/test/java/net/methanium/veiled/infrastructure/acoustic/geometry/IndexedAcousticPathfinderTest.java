package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathfinder;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticPathfinder;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticTraversal;

import org.junit.jupiter.api.Test;
import net.minecraft.core.*;
import static org.junit.jupiter.api.Assertions.*;

class IndexedAcousticPathfinderTest {
    @Test void targetedSearchStopsAfterSettlingTheListeners() {
        var grid = AcousticTestGrid.line(50, AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(grid);
        var portals = new PortalStateTracker(topology.portals(), ignored -> null);
        var traversal = new IndexedAcousticTraversal(topology, portals);
        var profile = net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER;
        var source = BlockPos.ZERO;
        var target = new BlockPos(4, 0, 0);
        var key = new net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey(
            source, AcousticMedium.AIR, AcousticMode.DAY, profile, 0, 0);
        var pathfinder = new IndexedAcousticPathfinder();
        var request = new net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldRequest(
            key, traversal, java.util.Set.of(target), 0);
        var targeted = pathfinder.search(request);
        var full = pathfinder.search(traversal, source, AcousticMedium.AIR, AcousticMode.DAY, profile);

        assertTrue(targeted.projected());
        assertEquals(full.costAt(target), targeted.costAt(target));
        assertTrue(targeted.visitedCells() < full.visitedCells());
        assertFalse(targeted.covers(java.util.Set.of(new BlockPos(5, 0, 0))));
    }

    @Test void indexedSearchMatchesReferenceAcrossDirectedPortalStatesAndModes() {
        for (var kind : PortalKind.values()) for (var face : Direction.values()) for (var medium : AcousticMedium.values()) {
            if (kind != PortalKind.TRAPDOOR && (!face.getAxis().isHorizontal() || medium != AcousticMedium.AIR)) continue;
            var grid = AcousticTestGrid.line(4, medium == AcousticMedium.AIR ? AcousticCellType.AIR : AcousticCellType.WATER);
            var pos = new BlockPos(2, 0, 0);
            grid.set(grid.index(pos), AcousticCellType.PORTAL);
            var topology = AcousticTestGrid.topology(grid, java.util.List.of(new PortalDescriptor(pos, kind, face, medium)));
            var portals = new PortalStateTracker(topology.portals(), ignored -> new PortalRuntimeState(true, FaceMask.blocking(face), medium));
            portals.tick();
            var reference = new AcousticPathfinder(topology, portals);
            var indexed = new IndexedAcousticPathfinder();
            var traversal = new IndexedAcousticTraversal(topology, portals);
            for (var mode : AcousticMode.values()) {
                for (int sourceIndex = 0; sourceIndex < grid.cellCount(); sourceIndex++) {
                    var source = new AcousticLocation(new BlockPos(grid.xAt(sourceIndex), grid.yAt(sourceIndex), grid.zAt(sourceIndex)), medium);
                    var expected = reference.search(source, mode);
                    var actual = indexed.search(traversal, source.pos(), medium, mode, AcousticListeningProfile.PARTICIPANT);
                    for (int i = 0; i < grid.cellCount(); i++) {
                        var target = new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i));
                        assertEquals(expected.costAt(target), actual.costAt(target));
                    }
                }
            }
        }
    }
    @Test void observerBudgetAndClosedGateMatchTheReferenceTraversal() {
        var grid = AcousticTestGrid.line(51, AcousticCellType.AIR);
        var gate = new BlockPos(1, 0, 0);
        grid.set(grid.index(gate), AcousticCellType.PORTAL);
        var portal = new PortalDescriptor(gate, PortalKind.FENCE_GATE, Direction.EAST, AcousticMedium.AIR);
        var topology = AcousticTestGrid.topology(grid, java.util.List.of(portal));
        var portals = new PortalStateTracker(topology.portals(), ignored -> new PortalRuntimeState(true, FaceMask.ALL, AcousticMedium.AIR));
        portals.tick();
        var profile = net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER;
        var source = new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR);
        var reference = new AcousticPathfinder(topology, portals).search(source, AcousticMode.NIGHT, profile);
        var indexed = new IndexedAcousticPathfinder().search(new IndexedAcousticTraversal(topology, portals),
            BlockPos.ZERO, AcousticMedium.AIR, AcousticMode.NIGHT, profile);
        for (int index = 0; index < grid.cellCount(); index++) {
            var pos = new BlockPos(grid.xAt(index), grid.yAt(index), grid.zAt(index));
            assertEquals(reference.costAt(pos), indexed.costAt(pos));
        }
        assertEquals(50, indexed.costAt(new BlockPos(45, 0, 0)));
        assertEquals(AcousticConstants.IMPASSABLE, indexed.costAt(new BlockPos(46, 0, 0)));
        var participant = new IndexedAcousticPathfinder().search(new IndexedAcousticTraversal(topology, portals),
            BlockPos.ZERO, AcousticMedium.AIR, AcousticMode.DAY, AcousticListeningProfile.PARTICIPANT);
        assertEquals(AcousticConstants.IMPASSABLE, participant.costAt(new BlockPos(2, 0, 0)));
    }

}
