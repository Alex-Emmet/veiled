package net.methanium.veiled.acoustic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.acoustic.access.PlayerRoomResolver;
import net.methanium.veiled.config.GameConfigs;
import net.methanium.veiled.map.*;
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
        for (var facing : Direction.Plane.HORIZONTAL) {
            var topology = AcousticTopologyCompiler.compile(map(false), bounds, Map.of(), cells(facing));
            assertTrue(new AcousticMapValidator().validate(map(false), topology).valid());
            var room = topology.nightRooms().roomAt(BlockPos.ZERO);
            for (var pos : List.of(door, door.above())) {
                assertEquals(Direction.EAST, topology.portalAt(pos).referenceFace());
                assertEquals(room, topology.nightRooms().roomAt(pos));
                assertFalse(topology.publishedGeometry().canCross(bounds.index(pos), bounds.index(pos.east()), Direction.EAST));
                assertFalse(topology.publishedGeometry().canCross(bounds.index(pos.east()), bounds.index(pos), Direction.WEST));
            }
            assertEquals(room, new PlayerRoomResolver().occupiedRoom(door, door.above(), topology));
            assertTrue(NightMovementBoundary.segmentStaysInRoom(topology, Vec3.atCenterOf(BlockPos.ZERO), Vec3.atCenterOf(door), room));
            assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, Vec3.atCenterOf(door), Vec3.atCenterOf(door.east()), room));
            var bytes = new java.io.ByteArrayOutputStream();
            AcousticTopologyCodec.write(bytes, topology);
            var decoded = AcousticTopologyCodec.read(new java.io.ByteArrayInputStream(bytes.toByteArray()));
            assertEquals(topology.portals(), decoded.portals());
            assertEquals(DoubleBlockHalf.UPPER, decoded.portalAt(door.above()).doorHalf());
        }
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

    @Test void sharedOwnedEntranceCompiles() {
        for (var facing : Direction.Plane.HORIZONTAL) {
            var map = map(true);
            var topology = AcousticTopologyCompiler.compile(map, bounds, Map.of(), cells(facing));
            assertTrue(new AcousticMapValidator().validate(map, topology).valid());
            var left = topology.nightRooms().roomAt(BlockPos.ZERO);
            var right = topology.nightRooms().roomAt(new BlockPos(2, 0, 0));
            assertNotEquals(left, right);
            for (var pos : List.of(door, door.above())) {
                assertEquals(Direction.EAST, topology.portalAt(pos).referenceFace());
                assertEquals(left, topology.nightRooms().roomAt(pos));
                assertFalse(topology.publishedGeometry().canCross(
                    bounds.index(pos), bounds.index(pos.east()), Direction.EAST));
            }
        }
    }

    @Test void openTrapdoorFramedDoorUsesRoomBoundaryForEveryFacing() {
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
            var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
            cells[area.index(BlockPos.ZERO)] = lower;
            cells[area.index(BlockPos.ZERO.above())] = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);

            var topology = AcousticTopologyCompiler.compile(map, area, Map.of(), cells);
            assertTrue(new AcousticMapValidator().validate(map, topology).valid(), facing.toString());
            var inside = topology.nightRooms().roomAt(BlockPos.ZERO.west());
            var outside = topology.nightRooms().roomAt(BlockPos.ZERO.east());
            assertNotNull(inside);
            assertNotNull(outside);
            assertNotEquals(inside, outside);
            for (var pos : List.of(BlockPos.ZERO, BlockPos.ZERO.above())) {
                assertEquals(Direction.EAST, topology.portalAt(pos).referenceFace());
                assertEquals(inside, topology.nightRooms().roomAt(pos));
            }
        }
    }
}
