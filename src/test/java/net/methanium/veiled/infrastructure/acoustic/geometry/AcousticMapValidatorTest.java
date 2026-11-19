package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticMapValidator;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.position.RuntimePositionPlanBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

class AcousticMapValidatorTest {
    private static MapDefinition map() {
        var a = new PositionRegion(0, 0, 0, 0, 0, 1);
        var b = new PositionRegion(2, 0, 0, 0, 0, 1);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
            new CircularPlayArea(0, 0, 5), a, List.of(new PlayerSlot(a, a), new PlayerSlot(b, b)), List.of(a),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
    }
    @Test void missingAndSharedRoomsRejectStartupWithUsefulMessages() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        var shared = AcousticTestGrid.topology(cells);
        assertTrue(assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class, () -> new RuntimePositionPlanBuilder().build(map(), shared))
            .getMessage().contains("map.acoustic.shared_house_room"));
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
        assertTrue(report.issues().stream().anyMatch(issue -> issue.code().equals("map.acoustic.house_room_leak")));
    }

    @Test void sharedOwnedDoorIsValidButAnUpperAirBypassIsRejected() {
        for (boolean bypass : List.of(false, true)) {
            var cells = new AcousticGrid(-1, 3, -1, 2, -1, 1);
            for (int y = 0; y <= 1; y++) {
                cells.set(cells.index(0, y, 0), AcousticCellType.AIR);
                cells.set(cells.index(2, y, 0), AcousticCellType.AIR);
                cells.set(cells.index(1, y, 0), AcousticCellType.PORTAL);
            }
            if (bypass) cells.set(cells.index(1, 1, 0), AcousticCellType.AIR);
            var lower = new PortalDescriptor(new BlockPos(1, 0, 0), PortalKind.DOOR,
                Direction.EAST, AcousticMedium.AIR, DoubleBlockHalf.LOWER);
            var upper = new PortalDescriptor(new BlockPos(1, 1, 0), PortalKind.DOOR,
                Direction.EAST, AcousticMedium.AIR, DoubleBlockHalf.UPPER);
            var report = new AcousticMapValidator().validate(map(),
                AcousticTestGrid.topology(cells, bypass ? List.of(lower) : List.of(lower, upper)));
            if (bypass) {
                assertFalse(report.valid());
                assertTrue(report.issues().stream().anyMatch(issue ->
                    issue.code().equals("map.acoustic.shared_house_room")));
            } else {
                assertTrue(report.valid());
            }
        }
    }

    @Test void circularBoundaryAndBypassedBordersAreRejected() {
        var cells = new AcousticGrid(-7, 7, -1, 1, -7, 7);
        for (int x = 0; x <= 5; x++) cells.set(cells.index(x, 0, 0), AcousticCellType.AIR);
        var report = new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells));
        assertTrue(report.issues().stream().anyMatch(issue -> issue.code().equals("map.acoustic.house_room_leak")));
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
        assertTrue(report.issues().stream().anyMatch(issue -> issue.code().equals("map.acoustic.ineffective_room_border")));
    }
    @Test void underwaterAndOutOfBoundsAnchorsAreInvalid() {
        var cells = AcousticPathfinderTest.line(2, AcousticCellType.WATER);
        assertFalse(new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells)).valid());
        cells = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        cells.set(cells.index(2, 0, 0), AcousticCellType.SOLID);
        assertFalse(new AcousticMapValidator().validate(map(), AcousticTestGrid.topology(cells)).valid());
    }

    @Test void ownedEntranceRequiresExteriorInsideTheAcousticGridOnTheCorrectSide() {
        var house = new PositionRegion(0, 0, 0, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "entrance", "Entrance", "test",
            new CircularPlayArea(0, 0, 5), house, List.of(new PlayerSlot(house, house)), List.of(house),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
        for (boolean outsideGrid : List.of(false, true)) {
            var grid = new AcousticGrid(-1, outsideGrid ? 1 : 3, -1, 1, -1, 1);
            grid.set(grid.index(BlockPos.ZERO), AcousticCellType.AIR);
            var entrance = new BlockPos(1, 0, 0);
            grid.set(grid.index(entrance), AcousticCellType.PORTAL);
            var topology = AcousticTestGrid.topology(grid, List.of(new PortalDescriptor(entrance, PortalKind.FENCE_GATE,
                net.minecraft.core.Direction.EAST, AcousticMedium.AIR)));
            var report = new AcousticMapValidator().validate(map, topology);
            assertFalse(report.valid());
            assertTrue(report.issues().stream().anyMatch(issue -> issue.code().equals("map.acoustic.invalid_entrance_boundary")));
        }
        var grid = new AcousticGrid(-1, 3, -1, 1, -1, 1);
        for (int x = 0; x <= 2; x++) grid.set(grid.index(x, 0, 0), AcousticCellType.AIR);
        var entrance = new BlockPos(1, 0, 0);
        grid.set(grid.index(entrance), AcousticCellType.PORTAL);
        var wrongSide = AcousticTestGrid.topology(grid, List.of(new PortalDescriptor(entrance, PortalKind.FENCE_GATE,
            net.minecraft.core.Direction.WEST, AcousticMedium.AIR)));
        assertTrue(new AcousticMapValidator().validate(map, wrongSide).issues().stream().anyMatch(issue ->
            issue.code().equals("map.acoustic.invalid_entrance_boundary")));
    }
}
