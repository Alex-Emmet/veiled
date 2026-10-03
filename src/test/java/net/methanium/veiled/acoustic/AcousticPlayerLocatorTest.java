package net.methanium.veiled.acoustic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;

class AcousticPlayerLocatorTest {
    @Test void doorwayUsesPreviousNormalCellButNightHasNoFallback() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        var border = new BlockPos(1, 0, 0);
        cells.put(border.asLong(), AcousticCellType.ROOM_BORDER);
        var topology = new AcousticTopology(cells, Map.of());
        var locator = new AcousticPlayerLocator(topology);
        UUID player = UUID.randomUUID();
        var previous = locator.locate(player, BlockPos.ZERO, BlockPos.ZERO, AcousticMedium.AIR);
        assertEquals(previous, locator.locate(player, border, border, AcousticMedium.AIR));
        assertNull(topology.nightRooms().roomAt(border));
        assertNotNull(locator.locate(UUID.randomUUID(), border, border, AcousticMedium.AIR));
    }

    @Test void underwaterUsesEyeAndAirUsesBodyThenEye() {
        var body = BlockPos.ZERO;
        var eye = body.above();
        var topology = new AcousticTopology(Map.of(body.asLong(), AcousticCellType.WATER,
            eye.asLong(), AcousticCellType.AIR), Map.of());
        var locator = new AcousticPlayerLocator(topology);
        UUID id = UUID.randomUUID();
        assertEquals(eye, locator.locate(id, body, eye, AcousticMedium.AIR).pos());
        assertNull(locator.locate(id, body, eye, AcousticMedium.WATER));
        assertEquals(body, locator.locate(id, eye, body, AcousticMedium.WATER).pos());
    }
}
