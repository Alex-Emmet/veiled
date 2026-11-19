package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticMapValidator;
import net.methanium.veiled.infrastructure.acoustic.runtime.TrapdoorGeometry;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopologyCodec;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.infrastructure.acoustic.access.PlayerRoomResolver;
import net.methanium.veiled.config.model.GameConfigs;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class PortalBoundaryCompilerTest {
    @org.junit.jupiter.api.BeforeAll static void bootstrap() {
        AcousticClassifierTest.loadActualClassificationTags();
    }
    private final AcousticGrid bounds = new AcousticGrid(-1, 3, -1, 2, -1, 1);
    private final BlockPos door = new BlockPos(1, 0, 0);

    private MapDefinition map(boolean shared) {
        var house = new PositionRegion(0.5, 0, 0.5, 0, 0, 1);
        var outside = new PositionRegion(2.5, 0, 0.5, 0, 0, 1);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "entrance", "Entrance", "test",
            new CircularPlayArea(0, 0, 5), house, shared
                ? List.of(new PlayerSlot(house, house), new PlayerSlot(outside, outside))
                : List.of(new PlayerSlot(house, house)), List.of(house), GameConfigs.standard(), 1);
    }

    private BlockState[] cells(Direction facing) {
        var cells = new BlockState[bounds.cellCount()];
        java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
        var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing);
        for (int y = 0; y < 2; y++) {
            cells[bounds.index(0, y, 0)] = Blocks.AIR.defaultBlockState();
            cells[bounds.index(2, y, 0)] = Blocks.AIR.defaultBlockState();
            cells[bounds.index(door.above(y))] = lower.setValue(DoorBlock.HALF,
                y == 0 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
        }
        return cells;
    }

    @Test void oppositePhysicalFacingsResolveTheSameExteriorBoundaryAndDoorwayRoom() throws Exception {
        for (var facing : List.of(Direction.EAST, Direction.WEST)) {
            var topology = AcousticTopologyCompiler.compile(map(false), bounds, Map.of(), cells(facing));
            assertTrue(new AcousticMapValidator().validate(map(false), topology).valid());
            var room = topology.nightRooms().roomAt(BlockPos.ZERO);
            var sides = net.methanium.veiled.infrastructure.acoustic.access.DoorRoomSides.resolve(topology, door);
            for (var pos : List.of(door, door.above())) {
                assertEquals(Direction.EAST, topology.portalAt(pos).referenceFace());
                var expected = topology.portalAt(pos).closedPanelFace() == Direction.EAST
                    ? sides.interior() : sides.exterior();
                assertEquals(expected, topology.nightRooms().roomAt(pos));
                boolean blockedTowardEast = topology.portalAt(pos).closedPanelFace() == Direction.EAST;
                assertEquals(!blockedTowardEast,
                    topology.publishedGeometry().canCross(bounds.index(pos), bounds.index(pos.east()), Direction.EAST));
                assertEquals(!blockedTowardEast,
                    topology.publishedGeometry().canCross(bounds.index(pos.east()), bounds.index(pos), Direction.WEST));
            }
            assertEquals(topology.nightRooms().roomAt(door), new PlayerRoomResolver().occupiedRoom(door, door.above(), topology));
            assertEquals(topology.nightRooms().roomAt(door).equals(room),
                NightMovementBoundary.segmentStaysInRoom(topology, Vec3.atCenterOf(BlockPos.ZERO), Vec3.atCenterOf(door), room));
            assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, Vec3.atCenterOf(door), Vec3.atCenterOf(door.east()), room));
            var bytes = new java.io.ByteArrayOutputStream();
            AcousticTopologyCodec.write(bytes, topology);
            var decoded = AcousticTopologyCodec.read(new java.io.ByteArrayInputStream(bytes.toByteArray()));
            assertEquals(topology.portals(), decoded.portals());
            assertEquals(DoubleBlockHalf.UPPER, decoded.portalAt(door.above()).doorHalf());
        }
    }

    @Test void perpendicularDoorFailsPublicationCompilation() {
        for (var shared : List.of(false, true)) for (var facing : List.of(Direction.NORTH, Direction.SOUTH)) {
            var states = cells(facing);
            var failure = assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class,
                () -> AcousticTopologyCompiler.compile(map(shared), bounds, Map.of(), states));
            assertEquals("map.acoustic.door_collision_axis", failure.issues().getFirst().code());
            assertEquals(net.methanium.veiled.map.validation.IssueLocation.from(door), failure.issues().getFirst().location());
        }
    }

    @Test void unownedEntranceDoesNotRequireACollisionAxis() {
        var original = map(false);
        var unowned = new MapDefinition(MapDefinition.CURRENT_SCHEMA, original.id(), original.displayName(), "test",
            original.playArea(), original.daySpawn(), List.of(), original.executionPositions(), GameConfigs.standard(), 1);
        for (var facing : Direction.Plane.HORIZONTAL)
            assertDoesNotThrow(() -> AcousticTopologyCompiler.compile(unowned, bounds, Map.of(), cells(facing)));
    }

    @Test void incompleteOrMismatchedAssembliesFailCompilation() {
        for (var invalid : List.of(Blocks.AIR.defaultBlockState(), Blocks.IRON_DOOR.defaultBlockState()
                .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.FACING, Direction.EAST).setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER)
                .setValue(DoorBlock.HINGE, DoorHingeSide.RIGHT))) {
            var cells = cells(Direction.EAST);
            cells[bounds.index(door.above())] = invalid;
            var error = assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class,
                () -> AcousticTopologyCompiler.compile(map(false), bounds, Map.of(), cells));
            assertEquals("map.acoustic.malformed_door", error.issues().getFirst().code());
            assertEquals(net.methanium.veiled.map.validation.IssueLocation.from(door), error.issues().getFirst().location());
        }
    }

    @Test void decorativeDoorAgainstHouseWallDoesNotRequireAnEntranceAxis() {
        var cells = cells(Direction.NORTH);
        for (int y = 0; y < 2; y++) cells[bounds.index(2, y, 0)] = Blocks.STONE.defaultBlockState();
        var topology = AcousticTopologyCompiler.compile(map(false), bounds, Map.of(), cells);
        for (var pos : List.of(door, door.above())) assertTrue(topology.portalAt(pos).decorative());
    }

    @Test void interiorDoorWithBothSidesInTheHouseRoomIsDecorative() {
        var cells = cells(Direction.EAST);
        for (int x = 0; x <= 2; x++) cells[bounds.index(x, 0, 1)] = Blocks.AIR.defaultBlockState();
        var topology = AcousticTopologyCompiler.compile(map(false), bounds, Map.of(), cells);
        for (var pos : List.of(door, door.above())) assertTrue(topology.portalAt(pos).decorative());
        assertEquals(topology.nightRooms().roomAt(BlockPos.ZERO), topology.nightRooms().roomAt(door.east()));
    }

    @Test void protrudingDoorWithOutdoorAirBesideAndAboveItKeepsHouseClosed() {
        var area = new AcousticGrid(-2, 2, -1, 3, -2, 3);
        var house = new PositionRegion(.5, 0, 1.5, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "protruding-door", "Protruding door", "test",
            new CircularPlayArea(0, 0, 10), house, List.of(new PlayerSlot(house, house)), List.of(house), GameConfigs.standard(), 1);
        for (var facing : List.of(Direction.NORTH, Direction.SOUTH)) {
            var cells = new BlockState[area.cellCount()];
            java.util.Arrays.fill(cells, Blocks.AIR.defaultBlockState());
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 3; z++)
                cells[area.index(x, -1, z)] = Blocks.STONE.defaultBlockState();
            for (int y = 0; y <= 2; y++) for (int x = -1; x <= 1; x++) for (int z = 1; z <= 3; z++)
                if (x != 0 || z == 3 || y == 2) cells[area.index(x, y, z)] = Blocks.STONE.defaultBlockState();
            var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing);
            cells[area.index(BlockPos.ZERO)] = lower;
            cells[area.index(BlockPos.ZERO.above())] = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
            var topology = AcousticTopologyCompiler.compile(map, area, Map.of(), cells);
            assertTrue(new AcousticMapValidator().validate(map, topology).valid());
            var inside = topology.nightRooms().roomAt(BlockPos.ZERO.south());
            var sides = net.methanium.veiled.infrastructure.acoustic.access.DoorRoomSides.resolve(topology, BlockPos.ZERO);
            for (var pos : List.of(BlockPos.ZERO, BlockPos.ZERO.above())) {
                assertFalse(topology.portalAt(pos).decorative());
                assertEquals(Direction.NORTH, topology.portalAt(pos).referenceFace());
                var expected = topology.portalAt(pos).closedPanelFace() == topology.portalAt(pos).referenceFace()
                    ? sides.interior() : sides.exterior();
                assertEquals(expected, topology.nightRooms().roomAt(pos));
                assertNotEquals(inside, topology.nightRooms().roomAt(pos.east()));
                assertFalse(topology.publishedGeometry().canCross(area.index(pos), area.index(pos.east()), Direction.EAST));
            }
            assertFalse(topology.publishedGeometry().canCross(area.index(0, 1, 0), area.index(0, 2, 0), Direction.UP));
        }
    }

    @Test void trapdoorCanBoundAHouseOnTheOtherSideOfItsPlate() {
        var area = new AcousticGrid(-1, 1, -1, 3, -1, 1);
        var house = new PositionRegion(.5, 0, .5, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "ceiling-trapdoor", "Ceiling trapdoor", "test",
            new CircularPlayArea(0, 0, 5), house, List.of(new PlayerSlot(house, house)), List.of(house), GameConfigs.standard(), 1);
        var cells = new BlockState[area.cellCount()];
        java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
        cells[area.index(BlockPos.ZERO)] = Blocks.AIR.defaultBlockState();
        cells[area.index(BlockPos.ZERO.above())] = TrapdoorGeometry.boundaryState(Blocks.OAK_TRAPDOOR.defaultBlockState(), Direction.DOWN);
        cells[area.index(BlockPos.ZERO.above(2))] = Blocks.AIR.defaultBlockState();
        var topology = AcousticTopologyCompiler.compile(map, area, Map.of(), cells);
        assertFalse(topology.portalAt(BlockPos.ZERO.above()).decorative());
        assertNotEquals(topology.nightRooms().roomAt(BlockPos.ZERO), topology.nightRooms().roomAt(BlockPos.ZERO.above()));
        assertTrue(new AcousticMapValidator().validate(map, topology).valid());
    }

    @Test void sharedOwnedEntranceCompiles() {
        for (var facing : List.of(Direction.EAST, Direction.WEST)) {
            var map = map(true);
            var topology = AcousticTopologyCompiler.compile(map, bounds, Map.of(), cells(facing));
            assertTrue(new AcousticMapValidator().validate(map, topology).valid());
            var left = topology.nightRooms().roomAt(BlockPos.ZERO);
            var sides = net.methanium.veiled.infrastructure.acoustic.access.DoorRoomSides.resolve(topology, door);
            var right = topology.nightRooms().roomAt(new BlockPos(2, 0, 0));
            assertNotEquals(left, right);
            for (var pos : List.of(door, door.above())) {
                assertEquals(Direction.EAST, topology.portalAt(pos).referenceFace());
                var expected = topology.portalAt(pos).closedPanelFace() == topology.portalAt(pos).referenceFace()
                    ? sides.interior() : sides.exterior();
                assertEquals(expected, topology.nightRooms().roomAt(pos));
                boolean blockedTowardEast = topology.portalAt(pos).closedPanelFace() == Direction.EAST;
                assertEquals(!blockedTowardEast, topology.publishedGeometry().canCross(
                    bounds.index(pos), bounds.index(pos.east()), Direction.EAST));
            }
        }
    }

    @Test void stairRoofAndOpenTrapdoorFramedDoorFormAWallForEitherAxisFacing() {
        var area = new AcousticGrid(-3, 3, -1, 2, -2, 2);
        var house = new PositionRegion(-1.5, 0, 0.5, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "trapdoor-frame", "Trapdoor Frame", "test",
            new CircularPlayArea(0, 0, 6), house, List.of(new PlayerSlot(house, house)), List.of(house),
            GameConfigs.standard(), 1);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            var cells = new BlockState[area.cellCount()];
            java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
            for (int y = 0; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    for (int x : new int[]{-2, -1, 1, 2}) cells[area.index(x, y, z)] = Blocks.AIR.defaultBlockState();
                }
                for (int z : new int[]{-1, 1}) cells[area.index(0, y, z)] = TrapdoorGeometry.boundaryState(
                    Blocks.OAK_TRAPDOOR.defaultBlockState(), Direction.EAST);
            }
            for (int z = -1; z <= 1; z++) cells[area.index(0, 2, z)] = Blocks.OAK_STAIRS.defaultBlockState();
            var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
            cells[area.index(BlockPos.ZERO)] = lower;
            cells[area.index(BlockPos.ZERO.above())] = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);

            if (facing.getAxis() != Direction.Axis.X) {
                var failure = assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class,
                    () -> AcousticTopologyCompiler.compile(map, area, Map.of(), cells));
                assertEquals("map.acoustic.door_collision_axis", failure.issues().getFirst().code());
                assertEquals(net.methanium.veiled.map.validation.IssueLocation.from(BlockPos.ZERO), failure.issues().getFirst().location());
                continue;
            }
            var topology = AcousticTopologyCompiler.compile(map, area, Map.of(), cells);
            assertTrue(new AcousticMapValidator().validate(map, topology).valid(), facing.toString());
            var inside = topology.nightRooms().roomAt(BlockPos.ZERO.west());
            var outside = topology.nightRooms().roomAt(BlockPos.ZERO.east());
            var sides = net.methanium.veiled.infrastructure.acoustic.access.DoorRoomSides.resolve(topology, BlockPos.ZERO);
            assertNotNull(inside);
            assertNotNull(outside);
            assertNotEquals(inside, outside);
            for (var pos : List.of(BlockPos.ZERO, BlockPos.ZERO.above())) {
                assertEquals(Direction.EAST, topology.portalAt(pos).referenceFace());
                var expected = topology.portalAt(pos).closedPanelFace() == topology.portalAt(pos).referenceFace()
                    ? sides.interior() : sides.exterior();
                assertEquals(expected, topology.nightRooms().roomAt(pos));
            }
            for (int y = 0; y <= 1; y++) for (int z : new int[]{-1, 1}) {
                var pos = new BlockPos(0, y, z);
                assertFalse(topology.portalAt(pos).decorative());
                assertFalse(topology.publishedGeometry().canCross(area.index(pos), area.index(pos.east()), Direction.EAST));
            }
        }
    }

    @Test void trapdoorJambsInDifferentOwnedRoomsIdentifyTheWallAxis() {
        var area = new AcousticGrid(-2, 2, -1, 2, -3, 2);
        var house = new PositionRegion(-.5, 0, .5, 0, 0, 1);
        var otherHouse = new PositionRegion(.5, 0, -1.5, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "ambiguous-frame", "Ambiguous frame", "test",
            new CircularPlayArea(0, 0, 10), house, List.of(new PlayerSlot(house, house), new PlayerSlot(otherHouse, otherHouse)),
            List.of(house), GameConfigs.standard(), 1);
        for (var facing : List.of(Direction.EAST, Direction.WEST)) {
            var cells = new BlockState[area.cellCount()];
            java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
            for (int y = 0; y <= 1; y++) {
                for (var point : List.of(new BlockPos(-1, y, 0), new BlockPos(-1, y, 1), new BlockPos(0, y, -2),
                        new BlockPos(1, y, -1), new BlockPos(1, y, 0), new BlockPos(1, y, 1)))
                    cells[area.index(point)] = Blocks.AIR.defaultBlockState();
                for (int z : new int[]{-1, 1}) cells[area.index(0, y, z)] = TrapdoorGeometry.boundaryState(
                    Blocks.CRIMSON_TRAPDOOR.defaultBlockState(), Direction.EAST);
                cells[area.index(0, y, 0)] = Blocks.CRIMSON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HALF, y == 0 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
            }
            for (int z = -1; z <= 1; z++) cells[area.index(0, 2, z)] = Blocks.CRIMSON_STAIRS.defaultBlockState();
            var topology = AcousticTopologyCompiler.compile(map, area, Map.of(), cells);
            assertTrue(new AcousticMapValidator().validate(map, topology).valid());
            for (var point : List.of(BlockPos.ZERO, BlockPos.ZERO.above())) {
                assertEquals(Direction.EAST, topology.portalAt(point).referenceFace());
                assertFalse(topology.portalAt(point).decorative());
            }
        }
    }

    @Test void ambiguousCrossRoomDoorWithoutFrameEvidenceStillFails() {
        var area = new AcousticGrid(-2, 2, -1, 2, -2, 2);
        var house = new PositionRegion(-.5, 0, .5, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "ambiguous-door", "Ambiguous door", "test",
            new CircularPlayArea(0, 0, 10), house, List.of(new PlayerSlot(house, house)), List.of(house), GameConfigs.standard(), 1);
        var cells = new BlockState[area.cellCount()];
        java.util.Arrays.fill(cells, Blocks.STONE.defaultBlockState());
        for (int y = 0; y <= 1; y++) {
            for (var point : List.of(new BlockPos(-1, y, 0), new BlockPos(-1, y, 1), new BlockPos(0, y, 1),
                    new BlockPos(1, y, 0), new BlockPos(1, y, -1), new BlockPos(0, y, -1)))
                cells[area.index(point)] = Blocks.AIR.defaultBlockState();
            cells[area.index(0, y, 0)] = Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.HALF, y == 0 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
        }
        var error = assertThrows(net.methanium.veiled.map.validation.MapCompilationException.class,
            () -> AcousticTopologyCompiler.compile(map, area, Map.of(), cells));
        assertEquals("map.acoustic.ambiguous_entrance_axis", error.issues().getFirst().code());
    }
}
