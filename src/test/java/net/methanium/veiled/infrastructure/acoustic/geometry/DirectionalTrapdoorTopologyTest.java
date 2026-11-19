package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathfinder;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

class DirectionalTrapdoorTopologyTest {
    @Test void eachBlockedFaceSeparatesOnlyThatNeighborInBothMedia() {
        for (var medium : AcousticMedium.values()) {
            for (var face : Direction.values()) {
                var grid = new AcousticGrid(-1, 1, -1, 1, -1, 1);
                for (var direction : Direction.values()) grid.set(grid.index(BlockPos.ZERO.relative(direction)),
                    medium == AcousticMedium.AIR ? AcousticCellType.AIR : AcousticCellType.WATER);
                grid.set(grid.index(BlockPos.ZERO), AcousticCellType.PORTAL);
                var portal = new PortalDescriptor(BlockPos.ZERO, PortalKind.TRAPDOOR, face, medium);
                var topology = AcousticTestGrid.topology(grid, List.of(portal));
                var room = topology.nightRooms().roomAt(BlockPos.ZERO);
                assertNotNull(room);
                var tracker = new PortalStateTracker(List.of(portal), ignored -> new PortalRuntimeState(true, FaceMask.blocking(face), medium));
                tracker.tick();
                var pathfinder = new AcousticPathfinder(topology, tracker);
                var source = new AcousticLocation(BlockPos.ZERO, medium);
                for (var direction : Direction.values()) {
                    var neighbor = BlockPos.ZERO.relative(direction);
                    assertEquals(direction != face, room.equals(topology.nightRooms().roomAt(neighbor)));
                    for (var mode : AcousticMode.values()) {
                        int expected = direction == face ? AcousticConstants.IMPASSABLE : AcousticConstants.STEP_COST;
                        assertEquals(expected, pathfinder.search(source, mode).costAt(neighbor));
                        var target = new AcousticLocation(neighbor, medium);
                        assertEquals(expected, pathfinder.trace(source, target, mode).cost());
                        assertEquals(expected, pathfinder.search(target, mode).costAt(BlockPos.ZERO));
                    }
                }
            }
        }
    }

    @Test void blockedEdgesStayClosedDespiteAnAlternatePathAndAtTiedCrossings() {
        var grid = new AcousticGrid(-1, 1, -1, 1, -1, 1);
        for (int i = 0; i < grid.cellCount(); i++) grid.set(i, AcousticCellType.AIR);
        grid.set(grid.index(BlockPos.ZERO), AcousticCellType.PORTAL);
        var topology = AcousticTestGrid.topology(grid, List.of(new PortalDescriptor(
            BlockPos.ZERO, PortalKind.TRAPDOOR, Direction.EAST, AcousticMedium.AIR)));
        var room = topology.nightRooms().roomAt(BlockPos.ZERO);
        assertEquals(room, topology.nightRooms().roomAt(BlockPos.ZERO.east()));
        var center = new Vec3(0.5, 0.5, 0.5);
        for (var target : List.of(center.add(1, 0, 0), center.add(1, 1, 0), center.add(1, 1, 1))) {
            assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, center, target, room));
            assertFalse(NightMovementBoundary.segmentStaysInRoom(topology, target, center, room));
        }
        for (var target : List.of(center.add(-1, 0, 0), center.add(-1, 1, 0), center.add(-1, 1, 1))) {
            assertTrue(NightMovementBoundary.segmentStaysInRoom(topology, center, target, room));
            assertTrue(NightMovementBoundary.segmentStaysInRoom(topology, target, center, room));
        }
    }

    @Test void adjacentUprightTrapdoorsFormAnUnbrokenWall() {
        var grid = new AcousticGrid(-1, 1, 0, 2, 0, 2);
        for (int i = 0; i < grid.cellCount(); i++) grid.set(i, AcousticCellType.AIR);
        var portals = new java.util.ArrayList<PortalDescriptor>();
        for (int y = 0; y <= 2; y++) for (int z = 0; z <= 2; z++) {
            var pos = new BlockPos(0, y, z);
            grid.set(grid.index(pos), AcousticCellType.PORTAL);
            portals.add(new PortalDescriptor(pos, PortalKind.TRAPDOOR, Direction.EAST, AcousticMedium.AIR));
        }
        var topology = AcousticTestGrid.topology(grid, portals);
        assertEquals(topology.nightRooms().roomAt(new BlockPos(-1, 1, 1)), topology.nightRooms().roomAt(new BlockPos(0, 1, 1)));
        assertNotEquals(topology.nightRooms().roomAt(new BlockPos(0, 1, 1)), topology.nightRooms().roomAt(new BlockPos(1, 1, 1)));
    }
}
