package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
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
                    var actual = indexed.search(grid, traversal, sourceIndex, medium, mode);
                    for (int i = 0; i < grid.cellCount(); i++) assertEquals(expected.costAt(new BlockPos(grid.xAt(i), grid.yAt(i), grid.zAt(i))), actual.costAt(i));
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
        var indexed = new IndexedAcousticPathfinder().search(grid, new IndexedAcousticTraversal(topology, portals),
            grid.index(BlockPos.ZERO), AcousticMedium.AIR, AcousticMode.NIGHT, profile);
        for (int index = 0; index < grid.cellCount(); index++)
            assertEquals(reference.costAt(new BlockPos(grid.xAt(index), grid.yAt(index), grid.zAt(index))), indexed.costAt(index));
        assertEquals(50, indexed.costAt(grid.index(45, 0, 0)));
        assertEquals(AcousticConstants.IMPASSABLE, indexed.costAt(grid.index(46, 0, 0)));
        var participant = new IndexedAcousticPathfinder().search(grid, new IndexedAcousticTraversal(topology, portals),
            grid.index(BlockPos.ZERO), AcousticMedium.AIR, AcousticMode.DAY);
        assertEquals(AcousticConstants.IMPASSABLE, participant.costAt(grid.index(2, 0, 0)));
    }

}
