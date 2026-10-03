package net.methanium.veiled.acoustic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class PortalRuntimeTest {
    @Test void doorChangesInvalidateVoiceButNeverNightTopology() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        var door = new BlockPos(1, 0, 0);
        var listener = new BlockPos(2, 0, 0);
        cells.put(door.asLong(), AcousticCellType.PORTAL);
        var topology = new AcousticTopology(cells, Map.of(door.asLong(), new PortalDescriptor(door, PortalKind.DOOR)));
        var rooms = topology.nightRooms();
        boolean[] open = {true};
        var tracker = new PortalStateTracker(topology.portals(), ignored -> open[0]);
        var pathfinder = new AcousticPathfinder(topology, tracker);
        var source = new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR);
        tracker.tick();
        assertEquals(7, pathfinder.search(source).costAt(listener));
        long before = tracker.revision();
        open[0] = false;
        tracker.tick();
        assertTrue(tracker.revision() > before);
        assertEquals(AcousticConstants.IMPASSABLE, pathfinder.search(source).costAt(listener));
        before = tracker.revision();
        open[0] = true;
        tracker.tick();
        assertTrue(tracker.revision() > before);
        assertEquals(7, pathfinder.search(source).costAt(listener));
        assertSame(rooms, topology.nightRooms());
        before = tracker.revision();
        tracker.tick();
        assertEquals(before, tracker.revision());
    }
}
