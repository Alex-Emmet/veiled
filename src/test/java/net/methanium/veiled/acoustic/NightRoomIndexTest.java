package net.methanium.veiled.acoustic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class NightRoomIndexTest {
    @Test void adjacentAirBelongsToOneRoom() {
        var rooms = new NightRoomIndex(AcousticPathfinderTest.line(2, AcousticCellType.AIR));
        assertEquals(rooms.roomAt(BlockPos.ZERO), rooms.roomAt(new BlockPos(2, 0, 0)));
    }
    @Test void bordersSolidsAndEveryPortalSeparateNightRooms() {
        for (var boundary : new AcousticCellType[]{AcousticCellType.ROOM_BORDER, AcousticCellType.SOLID, AcousticCellType.PORTAL}) {
            var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
            cells.put(new BlockPos(1, 0, 0).asLong(), boundary);
            var topology = new AcousticTopology(cells, boundary == AcousticCellType.PORTAL ? Map.of(
                new BlockPos(1, 0, 0).asLong(), new PortalDescriptor(new BlockPos(1, 0, 0), PortalKind.DOOR)) : Map.of());
            var before = topology.nightRooms().roomAt(BlockPos.ZERO);
            assertNotEquals(before, topology.nightRooms().roomAt(new BlockPos(2, 0, 0)));
            assertNull(topology.nightRooms().roomAt(new BlockPos(1, 0, 0)));
            boolean[] open = {false};
            var tracker = new PortalStateTracker(topology.portals(), ignored -> open[0]);
            tracker.tick();
            open[0] = true;
            tracker.tick();
            assertEquals(before, topology.nightRooms().roomAt(BlockPos.ZERO));
        }
    }
    @Test void airAndWaterHaveSeparateRoomComponents() {
        var rooms = new NightRoomIndex(Map.of(BlockPos.ZERO.asLong(), AcousticCellType.AIR,
            new BlockPos(1, 0, 0).asLong(), AcousticCellType.WATER));
        assertNotEquals(rooms.roomAt(BlockPos.ZERO), rooms.roomAt(new BlockPos(1, 0, 0)));
    }
}
