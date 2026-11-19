package net.methanium.veiled.infrastructure.acoustic.geometry;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

class NightMovementBoundaryTest {
    @Test void alternateRouteDoesNotPermitCrossingBorderPortalOrSolid() {
        for (var forbidden : new AcousticCellType[] {AcousticCellType.ROOM_BORDER, AcousticCellType.PORTAL, AcousticCellType.SOLID}) {
            var grid = new AcousticGrid(-2, 2, 0, 1, -1, 1);
            for (int index = 0; index < grid.cellCount(); index++) grid.set(index, AcousticCellType.AIR);
            grid.set(grid.index(0, 0, 0), forbidden);
            var topology = AcousticTestGrid.topology(grid);
            var from = new Vec3(-1.5, 0.5, 0.5);
            var to = new Vec3(1.5, 0.5, 0.5);
            var room = topology.nightRooms().roomAt(BlockPos.containing(from));
            assertEquals(room, topology.nightRooms().roomAt(BlockPos.containing(to)));
            assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, from, to, room));
            assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, to, from, room));
            assertTrue(NightMovementBoundary.segmentStaysInRoom(topology, from, from.add(0, 0, -1), room));
            assertTrue(NightMovementBoundary.segmentStaysInRoom(topology, from, from, room));
        }
    }

    @Test void differentRoomAndOutOfBoundsEndpointsAreRejected() {
        var grid = AcousticPathfinderTest.line(2, AcousticCellType.AIR);
        grid.set(grid.index(1, 0, 0), AcousticCellType.PORTAL);
        var topology = AcousticTestGrid.topology(grid);
        var room = topology.nightRooms().roomAt(BlockPos.ZERO);
        var from = new Vec3(0.5, 0.5, 0.5);
        assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, from, new Vec3(2.5, 0.5, 0.5), room));
        assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, from, new Vec3(1000000, 0.5, 0.5), room));
        assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, from, new Vec3(Double.NaN, 0, 0), room));
    }

    @Test void diagonalCornerCannotSkipBoundaryCell() {
        var grid = new AcousticGrid(0, 2, 0, 2, 0, 2);
        for (int index = 0; index < grid.cellCount(); index++) grid.set(index, AcousticCellType.AIR);
        grid.set(grid.index(1, 0, 0), AcousticCellType.ROOM_BORDER);
        var topology = AcousticTestGrid.topology(grid);
        var room = topology.nightRooms().roomAt(BlockPos.ZERO);
        assertFalse(NightMovementBoundary.segmentStaysInRoom(topology,
            new Vec3(0.5, 0.5, 0.5), new Vec3(1.5, 1.5, 1.5), room));
        assertFalse(NightMovementBoundary.segmentStaysInRoom(topology,
            new Vec3(1.5, 1.5, 1.5), new Vec3(0.5, 0.5, 0.5), room));
    }

    @Test void exactVoxelEndpointsAndWaterRemainTraversable() {
        var grid = new AcousticGrid(-2, 2, -2, 2, -2, 2);
        for (int index = 0; index < grid.cellCount(); index++) grid.set(index, AcousticCellType.WATER);
        var topology = AcousticTestGrid.topology(grid);
        var room = topology.nightRooms().roomAt(BlockPos.ZERO);
        assertTrue(NightMovementBoundary.segmentStaysInRoom(topology, Vec3.ZERO, new Vec3(-2, -2, -2), room));
        assertTrue(NightMovementBoundary.segmentStaysInRoom(topology, new Vec3(-2, -2, -2), Vec3.ZERO, room));
    }
}
