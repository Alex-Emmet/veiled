package net.methanium.veiled.infrastructure.acoustic.geometry;

import static org.junit.jupiter.api.Assertions.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class AcousticGridTest {
    @Test void coordinateRoundTripsAndNeighborsNeverWrapRowsOrPlanes() {
        var grid = new AcousticGrid(-2, 3, -10, -8, 5, 8);
        assertEquals(0, grid.index(-2, -10, 5));
        assertEquals(grid.cellCount() - 1, grid.index(3, -8, 8));
        for (int index = 0; index < grid.cellCount(); index++) {
            var pos = new BlockPos(grid.xAt(index), grid.yAt(index), grid.zAt(index));
            assertEquals(index, grid.index(pos));
            for (Direction direction : Direction.values())
                assertEquals(grid.index(pos.relative(direction)), grid.neighbor(index, direction));
        }
        assertEquals(-1, grid.neighbor(0, Direction.WEST));
        assertEquals(-1, grid.neighbor(0, Direction.DOWN));
        assertEquals(-1, grid.neighbor(0, Direction.NORTH));
    }

    @Test void defaultAndOutOfBoundsCellsAreSolid() {
        var grid = new AcousticGrid(-1, 1, -5, 5, -1, 1);
        for (var pos : new BlockPos[]{new BlockPos(0, -6, 0), new BlockPos(0, 6, 0),
                new BlockPos(-2, 0, 0), new BlockPos(2, 0, 0), new BlockPos(0, 0, -2), new BlockPos(0, 0, 2)}) {
            assertEquals(-1, grid.index(pos));
            assertEquals(AcousticCellType.SOLID, grid.typeAt(pos));
        }
        for (var type : AcousticCellType.values()) {
            grid.set(0, type);
            assertEquals(type, grid.typeAt(0));
        }
        assertEquals(AcousticCellType.SOLID, grid.typeAt(1));
        assertThrows(IllegalArgumentException.class, () -> new AcousticGrid(1, 0, 0, 0, 0, 0));
        assertThrows(ArithmeticException.class, () -> new AcousticGrid(0, Integer.MAX_VALUE, 0, 0, 0, 0));
    }

    @Test void roomIdsAreIndependentOfIncrementSizeAndSolidSeedsAreBudgeted() {
        var grid = new AcousticGrid(-2, 2, -1, 1, -2, 2);
        for (int index = 0; index < grid.cellCount(); index++)
            grid.set(index, grid.xAt(index) == 0 ? AcousticCellType.ROOM_BORDER
                : grid.yAt(index) == 1 ? AcousticCellType.WATER : AcousticCellType.AIR);
        var first = new NightRoomIndexBuilder(grid);
        var second = new NightRoomIndexBuilder(grid);
        assertThrows(IllegalStateException.class, first::finish);
        while (!first.complete()) assertTrue(first.step(1) <= 1);
        while (!second.complete()) assertTrue(second.step(17) <= 17);
        var a = first.finish();
        var b = second.finish();
        for (int index = 0; index < grid.cellCount(); index++) {
            var pos = new BlockPos(grid.xAt(index), grid.yAt(index), grid.zAt(index));
            assertEquals(a.roomAt(pos), b.roomAt(pos));
        }
        var solid = new NightRoomIndexBuilder(new AcousticGrid(0, 100, 0, 0, 0, 0));
        assertEquals(1, solid.step(1));
        assertEquals(1, solid.seedsProcessed());
        assertFalse(solid.complete());
    }
}
