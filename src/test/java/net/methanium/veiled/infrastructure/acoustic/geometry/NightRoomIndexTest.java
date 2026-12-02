package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class NightRoomIndexTest {
    @Test void adjacentAirBelongsToOneRoom() {
        var rooms = AcousticTestGrid.rooms(AcousticPathfinderTest.line(2, AcousticCellType.AIR));
        assertEquals(rooms.roomAt(BlockPos.ZERO), rooms.roomAt(new BlockPos(2, 0, 0)));
    }
    @Test void bordersSolidsAndEveryPortalSeparateNightRooms() {
        for (var boundary : new AcousticCellType[]{AcousticCellType.ROOM_BORDER, AcousticCellType.SOLID, AcousticCellType.PORTAL}) {
            var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
            cells.set(cells.index(1, 0, 0), boundary);
            var topology = AcousticTestGrid.topology(cells);
            var before = topology.nightRooms().roomAt(BlockPos.ZERO);
            assertNotEquals(before, topology.nightRooms().roomAt(new BlockPos(2, 0, 0)));
            if (boundary == AcousticCellType.PORTAL)
                assertEquals(before, topology.nightRooms().roomAt(new BlockPos(1, 0, 0)));
            else assertNull(topology.nightRooms().roomAt(new BlockPos(1, 0, 0)));
            boolean[] open = {false};
            var tracker = new PortalStateTracker(topology.portals(), ignored -> new PortalRuntimeState(true, open[0] ? FaceMask.NONE : FaceMask.ALL, AcousticMedium.AIR));
            tracker.tick();
            open[0] = true;
            tracker.tick();
            assertEquals(before, topology.nightRooms().roomAt(BlockPos.ZERO));
        }
    }
    @Test void airAndWaterHaveSeparateRoomComponents() {
        var grid = AcousticTestGrid.line(1, AcousticCellType.AIR);
        grid.set(grid.index(1, 0, 0), AcousticCellType.WATER);
        var rooms = AcousticTestGrid.rooms(grid);
        assertNotEquals(rooms.roomAt(BlockPos.ZERO), rooms.roomAt(new BlockPos(1, 0, 0)));
    }
}
