package net.methanium.veiled.acoustic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.map.*;
import net.methanium.veiled.position.RuntimePositionPlanBuilder;
import net.minecraft.core.BlockPos;

class AcousticMapValidatorTest {
    private static MapDefinition map() {
        var a = new PositionRegion(0, 0, 0, 0, 0, 1);
        var b = new PositionRegion(2, 0, 0, 0, 0, 1);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
            new CircularPlayArea(0, 0, 5), a, List.of(new PlayerSlot(a, a), new PlayerSlot(b, b)), List.of(a),
            net.methanium.veiled.config.GameConfigs.standard(), 1);
    }
    @Test void missingAndSharedRoomsRejectStartupWithUsefulMessages() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        var shared = AcousticTestGrid.topology(cells);
        assertTrue(assertThrows(IllegalStateException.class, () -> new RuntimePositionPlanBuilder().build(map(), shared))
            .getMessage().contains("Player slots 0 and 1 share the same night room"));
        cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        cells.set(cells.index(BlockPos.ZERO), AcousticCellType.SOLID);
        assertFalse(new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells)).valid());
    }
    @Test void separatedHouseRoomsProduceAnImmutablePlan() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        cells.set(cells.index(1, 0, 0), AcousticCellType.ROOM_BORDER);
        var plan = new RuntimePositionPlanBuilder().build(map(), AcousticTestGrid.topology(cells));
        assertNotEquals(plan.houseRoom(0), plan.houseRoom(1));
        assertThrows(UnsupportedOperationException.class, () -> plan.houseRooms().clear());
        assertThrows(IllegalStateException.class, () -> plan.houseRoom(2));
    }
    @Test void underwaterAndOutOfBoundsAnchorsAreInvalid() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.WATER);
        assertFalse(new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells)).valid());
        cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.SOLID);
        assertFalse(new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells)).valid());
    }
}
