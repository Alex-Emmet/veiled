package net.methanium.veiled.acoustic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class AcousticPathfinderTest {
    static Map<Long, AcousticCellType> line(int length, AcousticCellType type) {
        var cells = new HashMap<Long, AcousticCellType>();
        for (int x = 0; x <= length; x++) cells.put(new BlockPos(x, 0, 0).asLong(), type);
        return cells;
    }
    static AcousticDistanceField search(Map<Long, AcousticCellType> cells, boolean open, AcousticMedium medium) {
        var descriptors = new HashMap<Long, PortalDescriptor>();
        cells.forEach((key, type) -> {
            if (type == AcousticCellType.PORTAL) descriptors.put(key, new PortalDescriptor(BlockPos.of(key), PortalKind.DOOR));
        });
        var topology = new AcousticTopology(cells, descriptors);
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
        cells.put(new BlockPos(2, 0, 0).asLong(), AcousticCellType.ROOM_BORDER);
        assertEquals(9, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
        cells.put(new BlockPos(1, 0, 0).asLong(), AcousticCellType.ROOM_BORDER);
        assertEquals(14, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
    }

    @Test void solidsAndClosedPortalsBlockButOpenPortalsCostSix() {
        var cells = line(2, AcousticCellType.AIR);
        var middle = new BlockPos(1, 0, 0);
        var end = new BlockPos(2, 0, 0);
        cells.put(middle.asLong(), AcousticCellType.SOLID);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, true, AcousticMedium.AIR).costAt(end));
        cells.put(middle.asLong(), AcousticCellType.PORTAL);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.AIR).costAt(end));
        assertEquals(7, search(cells, true, AcousticMedium.AIR).costAt(end));
    }

    @Test void airAndWaterNeverConnect() {
        var cells = line(2, AcousticCellType.WATER);
        assertEquals(2, search(cells, false, AcousticMedium.WATER).costAt(new BlockPos(2, 0, 0)));
        cells.put(BlockPos.ZERO.asLong(), AcousticCellType.AIR);
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(2, 0, 0)));
        assertEquals(AcousticConstants.IMPASSABLE, search(cells, false, AcousticMedium.WATER).costAt(new BlockPos(2, 0, 0)));
    }

    @Test void longerRouteWithoutBordersCanWin() {
        var cells = line(4, AcousticCellType.AIR);
        cells.put(new BlockPos(1, 0, 0).asLong(), AcousticCellType.ROOM_BORDER);
        cells.put(new BlockPos(3, 0, 0).asLong(), AcousticCellType.ROOM_BORDER);
        for (int x = 0; x <= 4; x++) cells.put(new BlockPos(x, 0, 1).asLong(), AcousticCellType.AIR);
        assertEquals(6, search(cells, false, AcousticMedium.AIR).costAt(new BlockPos(4, 0, 0)));
    }
}
