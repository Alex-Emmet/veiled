package net.methanium.veiled.infrastructure.acoustic.access;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

class PortalRoomIndexTest {
    @Test void doorCellRoomFollowsThePhysicalFreeSideWithoutChangingLogicalSides() {
        for (Direction panel : List.of(Direction.EAST, Direction.WEST)) {
            var grid = new AcousticGrid(-1, 1, 0, 1, 0, 0);
            var lower = BlockPos.ZERO;
            for (int y = 0; y <= 1; y++) {
                AcousticTestGrid.set(grid, new BlockPos(-1, y, 0), AcousticCellType.AIR);
                AcousticTestGrid.set(grid, new BlockPos(0, y, 0), AcousticCellType.PORTAL);
                AcousticTestGrid.set(grid, new BlockPos(1, y, 0), AcousticCellType.AIR);
            }
            var portals = List.of(
                new PortalDescriptor(lower, PortalKind.DOOR, Direction.EAST, AcousticMedium.AIR,
                    net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER,
                    PortalDescriptor.Classification.BOUNDARY, panel),
                new PortalDescriptor(lower.above(), PortalKind.DOOR, Direction.EAST, AcousticMedium.AIR,
                    net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER,
                    PortalDescriptor.Classification.BOUNDARY, panel));
            var topology = AcousticTestGrid.topology(grid, portals);
            var sides = DoorRoomSides.resolve(topology, lower);
            var expected = panel == Direction.EAST ? sides.interior() : sides.exterior();
            assertEquals(topology.nightRooms().roomAt(lower), expected);
            assertEquals(expected, topology.nightRooms().roomAt(lower.above()));
            assertEquals(Set.of(sides.interior(), sides.exterior()), new PortalRoomIndex(topology).rooms(lower));
        }
    }

    @Test void bothDoorHalvesUseTheUnionOfTheirEntranceAxes() {
        var grid = new AcousticGrid(-1, 1, 0, 1, -1, 1);
        var lower = BlockPos.ZERO;
        var upper = lower.above();
        for (var pos : List.of(lower, upper)) AcousticTestGrid.set(grid, pos, AcousticCellType.PORTAL);
        // The doorway joins its west interior and the other half, not outdoor air to its north.
        for (var pos : List.of(lower.west(), upper.east(), lower.north())) AcousticTestGrid.set(grid, pos, AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(grid, List.of(
            new PortalDescriptor(lower, PortalKind.DOOR, Direction.EAST, AcousticMedium.AIR,
                net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER, PortalDescriptor.Classification.BOUNDARY),
            new PortalDescriptor(upper, PortalKind.DOOR, Direction.EAST, AcousticMedium.AIR,
                net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER, PortalDescriptor.Classification.BOUNDARY)));
        var index = new PortalRoomIndex(topology);
        var expected = Set.of(topology.nightRooms().roomAt(lower.west()), topology.nightRooms().roomAt(upper.east()));
        assertEquals(expected, index.rooms(lower));
        assertEquals(expected, index.rooms(upper));
        assertNotEquals(topology.nightRooms().roomAt(lower.west()), topology.nightRooms().roomAt(lower.north()));
        assertEquals(topology.nightRooms().roomAt(lower), topology.nightRooms().roomAt(upper));
    }

    @Test void trapdoorAssociatesItsInternalRoomAndTheRoomAcrossItsPlate() {
        var grid = new AcousticGrid(-1, 1, -1, 1, -1, 1);
        AcousticTestGrid.set(grid, BlockPos.ZERO, AcousticCellType.PORTAL);
        for (var direction : Direction.values()) AcousticTestGrid.set(grid, BlockPos.ZERO.relative(direction), AcousticCellType.AIR);
        var topology = AcousticTestGrid.topology(grid, List.of(new PortalDescriptor(
            BlockPos.ZERO, PortalKind.TRAPDOOR, Direction.DOWN, AcousticMedium.AIR)));
        assertEquals(Set.of(topology.nightRooms().roomAt(BlockPos.ZERO), topology.nightRooms().roomAt(BlockPos.ZERO.below())),
            new PortalRoomIndex(topology).rooms(BlockPos.ZERO));
    }

    @Test void guestResolverRejectsSolidSamplesAndConflictingTrapdoorRooms() {
        var grid = new AcousticGrid(0, 0, 0, 2, 0, 0);
        AcousticTestGrid.set(grid, BlockPos.ZERO, AcousticCellType.AIR);
        AcousticTestGrid.set(grid, BlockPos.ZERO.above(), AcousticCellType.PORTAL);
        var topology = AcousticTestGrid.topology(grid, List.of(new PortalDescriptor(
            BlockPos.ZERO.above(), PortalKind.TRAPDOOR, Direction.DOWN, AcousticMedium.AIR)));
        var resolver = new PlayerRoomResolver();
        assertNull(resolver.occupiedRoom(BlockPos.ZERO, BlockPos.ZERO.above(), topology));
        assertNull(resolver.occupiedRoom(BlockPos.ZERO.above(2), BlockPos.ZERO, topology));
        assertEquals(topology.nightRooms().roomAt(BlockPos.ZERO), resolver.occupiedRoom(BlockPos.ZERO, BlockPos.ZERO, topology));
    }
}
