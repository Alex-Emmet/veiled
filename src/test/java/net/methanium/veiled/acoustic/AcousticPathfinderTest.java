package net.methanium.veiled.acoustic;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class AcousticPathfinderTest {
    static AcousticGrid line(int length, AcousticCellType type) {
        return AcousticTestGrid.line(length, type);
    }
    static AcousticDistanceField search(AcousticGrid cells, boolean open, AcousticMedium medium) {
        var topology = AcousticTestGrid.topology(cells);
        var tracker = new PortalStateTracker(topology.portals(), ignored -> open);
        tracker.tick();
        return new AcousticPathfinder(topology, tracker).search(new AcousticLocation(BlockPos.ZERO, medium));
    }

    @Test void thirtyIsAudibleAndThirtyOneIsExcluded() {
        var field = search(line(31, AcousticCellType.AIR), false, AcousticMedium.AIR);
        assertEquals(30, field.costAt(new BlockPos(30, 0, 0)));
        assertEquals(AcousticConstants.IMPASSABLE, field.costAt(new BlockPos(31, 0, 0)));
        assertTrue(field.distances().values().stream().allMatch(cost -> cost <= 30));
    }

    @Test void eachBorderAddsFiveToOrdinarySteps() {
        var cells = line(4, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.ROOM_BORDER);
        assertEquals(9, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
        cells.set(cells.index(1, 0, 0), AcousticCellType.ROOM_BORDER);
        assertEquals(14, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
    }

    @Test void solidsAndClosedPortalsBlockButOpenPortalsCostSix() {
        var cells = line(2, AcousticCellType.AIR);
        var middle = new BlockPos(1, 0, 0);
        var end = new BlockPos(2, 0, 0);
        cells.set(cells.index(middle), AcousticCellType.SOLID);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, true, AcousticMedium.AIR).costAt(end));
        cells.set(cells.index(middle), AcousticCellType.PORTAL);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.AIR).costAt(end));
        assertEquals(7, search(cells, true, AcousticMedium.AIR).costAt(end));
    }

    @Test void airAndWaterNeverConnect() {
        var cells = line(2, AcousticCellType.WATER);
        assertEquals(2, search(cells, false, AcousticMedium.WATER).costAt(new BlockPos(2, 0, 0)));
        cells.set(cells.index(BlockPos.ZERO), AcousticCellType.AIR);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(2, 0, 0)));
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.WATER).costAt(new BlockPos(2, 0, 0)));
    }

    @Test void longerRouteWithoutBordersCanWin() {
        var cells = line(4, AcousticCellType.AIR);
        cells.set(cells.index(1, 0, 0), AcousticCellType.ROOM_BORDER);
        cells.set(cells.index(3, 0, 0), AcousticCellType.ROOM_BORDER);
        for (int x = 0; x <= 4; x++) cells.set(cells.index(x, 0, 1), AcousticCellType.AIR);
        assertEquals(6, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
    }
}
