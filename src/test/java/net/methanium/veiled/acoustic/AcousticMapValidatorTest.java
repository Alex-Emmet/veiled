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
        var cells = new AcousticGrid(-1, 3, -1, 1, -1, 1);
        for (int x = 0; x <= 2; x++) cells.set(cells.index(x, 0, 0), AcousticCellType.AIR);
        cells.set(cells.index(1, 0, 0), AcousticCellType.ROOM_BORDER);
        var plan = new RuntimePositionPlanBuilder().build(map(), AcousticTestGrid.topology(cells));
        assertNotEquals(plan.houseRoom(0), plan.houseRoom(1));
        assertThrows(UnsupportedOperationException.class, () -> plan.houseRooms().clear());
        assertThrows(IllegalStateException.class, () -> plan.houseRoom(2));
    }

    @Test void houseRoomAtGridBoundaryIsRejected() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        cells.set(cells.index(1, 0, 0), AcousticCellType.ROOM_BORDER);
        var report = new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells));
        assertTrue(report.issues().stream().anyMatch(issue -> issue.diagnostic().contains("night room reaches the acoustic map boundary")));
    }

    @Test void sharedOwnedDoorAndAnUpperAirBypassAreRejected() {
        for (boolean bypass : List.of(false, true)) {
            var cells = new AcousticGrid(-1, 3, -1, 2, -1, 1);
            for (int y = 0; y <= 1; y++) {
                cells.set(cells.index(0, y, 0), AcousticCellType.AIR);
                cells.set(cells.index(2, y, 0), AcousticCellType.AIR);
                cells.set(cells.index(1, y, 0), AcousticCellType.PORTAL);
            }
            if (bypass) cells.set(cells.index(1, 1, 0), AcousticCellType.AIR);
            var report = new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells));
            assertFalse(report.valid());
            if (!bypass) assertTrue(report.issues().stream().anyMatch(issue ->
                issue.diagnostic().contains("one house on its voxel side")));
            if (bypass) assertTrue(report.issues().stream().anyMatch(issue ->
                issue.diagnostic().contains("Player slots 0 and 1 share the same night room")));
        }
    }

    @Test void circularBoundaryAndBypassedBordersAreRejected() {
        var cells = new AcousticGrid(-7, 7, -1, 1, -7, 7);
        for (int x = 0; x <= 5; x++) cells.set(cells.index(x, 0, 0), AcousticCellType.AIR);
        var report = new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells));
        assertTrue(report.issues().stream().anyMatch(issue -> issue.diagnostic().contains("night room reaches the acoustic map boundary")));
        cells = new AcousticGrid(-1, 3, -1, 1, -2, 1);
        for (int x = 0; x <= 2; x++) {
            cells.set(cells.index(x, 0, 0), AcousticCellType.AIR);
            cells.set(cells.index(x, 0, -1), AcousticCellType.AIR);
        }
        var border = new BlockPos(1, 0, 0);
        cells.set(cells.index(border), AcousticCellType.ROOM_BORDER);
        var rooms = new NightRoomIndexBuilder(cells);
        while (!rooms.complete()) rooms.step(10);
        var topology = new AcousticTopology(cells, rooms.finish(), List.of(border), List.of());
        report = new AcousticMapValidator().validate(map(), topology);
        assertTrue(report.issues().stream().anyMatch(issue -> issue.diagnostic().contains("does not separate two night rooms")));
    }
    @Test void underwaterAndOutOfBoundsAnchorsAreInvalid() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.WATER);
        assertFalse(new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells)).valid());
        cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.SOLID);
        assertFalse(new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells)).valid());
    }
}
