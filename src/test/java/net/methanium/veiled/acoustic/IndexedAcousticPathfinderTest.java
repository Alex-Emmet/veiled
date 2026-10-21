package net.methanium.veiled.acoustic;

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
}
