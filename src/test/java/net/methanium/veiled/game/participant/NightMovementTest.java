package net.methanium.veiled.game.participant;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.FaceMask;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticLocation;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMedium;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalRuntimeState;
import net.methanium.veiled.infrastructure.acoustic.runtime.PortalStateTracker;

import net.methanium.veiled.infrastructure.acoustic.search.AcousticPathfinder;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.position.*;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.core.BlockPos;

class NightMovementTest {
    @Test void nightCorrectionIsImmediateAndIndependentOfHearing() {
        for (var boundary : new AcousticCellType[]{AcousticCellType.ROOM_BORDER, AcousticCellType.PORTAL}) {
            for (boolean open : new boolean[]{true, false}) {
                var door = new BlockPos(1, 0, 0);
                var listener = new BlockPos(2, 0, 0);
                var grid = AcousticTestGrid.line(2, AcousticCellType.AIR);
                AcousticTestGrid.set(grid, door, boundary);
                var topology = AcousticTestGrid.topology(grid);
                var tracker = new PortalStateTracker(topology.portals(), ignored -> new PortalRuntimeState(true, open ? FaceMask.NONE : FaceMask.ALL, AcousticMedium.AIR));
                tracker.tick();
                var pathfinder = new AcousticPathfinder(topology, tracker);
                var room = topology.nightRooms().roomAt(BlockPos.ZERO);
                UUID id = UUID.randomUUID();
                BlockPos[] position = {BlockPos.ZERO};
                BlockPos[] valid = {null};
                int[] restores = {0};
                PlayerMovementPort movement = new PlayerMovementPort() {
                    public boolean online(UUID player) { return true; }
                    public boolean readyForContainment(UUID player) { return true; }
                    public PreparedPositionChange preparePositionState(UUID player, PositionState state) {
                        return preparePositionRelease(player);
                    }
                    public PreparedPositionChange preparePositionRelease(UUID player) {
                        return PreparedPositionChange.once(() -> {}, () -> valid[0] = null, installed -> {});
                    }
                    public void validatePlacement(UUID player, PositionAssignment assignment) {}
                    public boolean inside(UUID player, PositionConstraint constraint) {
                        return constraint instanceof PositionConstraint.Room required && required.room().equals(topology.nightRooms().roomAt(position[0]));
                    }
                    public void rememberValidPosition(UUID player) { valid[0] = position[0]; }
                    public void clearValidPosition(UUID player) { valid[0] = null; }
                    public void restoreLastValidPosition(UUID player, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) { restores[0]++; position[0] = valid[0]; }
                    public void teleport(UUID player, PositionRegion target, net.methanium.veiled.position.CorrectionReason reason) { fail("A valid previous position should be restored"); }
                };
                var controller = new PositionController(movement, ignored -> {});
                var house = new PositionRegion(0, 0, 0, 0, 0, 1);
                controller.assign(id, PositionAssignments.free(PositionKind.FREE, house));
                position[0] = listener;
                controller.tick(0);
                assertEquals(0, restores[0]);
                position[0] = BlockPos.ZERO;
                controller.assign(id, PositionAssignments.hardRoom(PositionKind.HOUSE, house, room));
                position[0] = door;
                controller.tick(1);
                if (boundary == AcousticCellType.PORTAL) {
                    assertEquals(0, restores[0]);
                    position[0] = listener;
                    controller.tick(2);
                }
                assertEquals(1, restores[0]);
                assertEquals(boundary == AcousticCellType.PORTAL ? door : BlockPos.ZERO, position[0]);
                assertNull(controller.transition(id));
                int expected = boundary == AcousticCellType.PORTAL && !open ? AcousticConstants.IMPASSABLE : 7;
                assertEquals(expected, pathfinder.search(new AcousticLocation(BlockPos.ZERO, AcousticMedium.AIR), net.methanium.veiled.infrastructure.acoustic.runtime.AcousticMode.DAY).costAt(listener));
            }
        }
    }
}
