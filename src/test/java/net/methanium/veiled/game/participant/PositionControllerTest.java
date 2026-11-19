package net.methanium.veiled.game.participant;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionController;
import net.methanium.veiled.position.PositionTiming;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionLockMode;

class PositionControllerTest {
    @Test
    void seatedPlayerNeedsNoGuidanceAndComplianceChangesPublishWithoutTransition() {
        UUID id = UUID.randomUUID();
        boolean[] inside = {true};
        int[] publications = {0};
        var target = new PositionRegion(1, 0, 1, 0, 0, 1);
        var movement = new PlayerMovementPort() {
            public boolean online(UUID player) { return true; }
            public boolean inside(UUID player, PositionConstraint constraint) { return inside[0]; }
            public void rememberValidPosition(UUID player) {}
            public void clearValidPosition(UUID player) {}
            public void restoreLastValidPosition(UUID player, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) { throw new AssertionError(); }
            public void pullTowardPosition(UUID player, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) {}
            public void teleport(UUID player, PositionRegion region, net.methanium.veiled.position.CorrectionReason reason) { inside[0] = true; }
        };
        var positions = new PositionController(net.methanium.veiled.config.model.GameConfigs.standard(), movement,
            player -> publications[0]++);
        positions.assign(id, PositionAssignments.free(PositionKind.MEETING_SEAT, target));
        assertTrue(positions.atAssignment(id));
        assertFalse(needsGuidance(positions, id));
        positions.tick(1);
        assertEquals(0, publications[0]);
        inside[0] = false;
        positions.tick(2);
        assertTrue(needsGuidance(positions, id));
        assertEquals(1, publications[0]);
        inside[0] = true;
        positions.tick(3);
        assertFalse(needsGuidance(positions, id));
        assertEquals(2, publications[0]);
        positions.assign(id, PositionAssignments.free(PositionKind.HOUSE, target));
        positions.tick(4);
        assertEquals(2, publications[0]);
    }

    private static boolean needsGuidance(PositionController positions, UUID id) {
        var assignment = positions.assignment(id);
        var target = assignment.target();
        return net.methanium.veiled.client.hud.ClientUiState.needsPositionGuidance(
            new net.methanium.veiled.network.view.gameplay.participant.PositionView(assignment.kind(), "test", target.x(), target.y(),
                target.z(), target.radius(), 0, positions.atAssignment(id)));
    }

    @Test
    void earlyArrivalClearsGuidanceDeadlineWithoutTeleporting() {
        UUID id = UUID.randomUUID();
        boolean[] arrived = {false};
        int[] teleports = {0};
        int[] publications = {0};
        var movement = new PlayerMovementPort() {
            public boolean online(UUID player) { return true; }
            public boolean inside(UUID player, PositionConstraint constraint) { return arrived[0]; }
            public void rememberValidPosition(UUID player) {}
            public void clearValidPosition(UUID player) {}
            public void restoreLastValidPosition(UUID player, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) { throw new AssertionError(); }
            public void pullTowardPosition(UUID player, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) {}
            public void teleport(UUID player, PositionRegion region, net.methanium.veiled.position.CorrectionReason reason) { teleports[0]++; }
        };
        var positions = new PositionController(net.methanium.veiled.config.model.GameConfigs.standard(), movement, player -> publications[0]++);
        var target = new PositionRegion(1, 0, 1, 0, 0, 1);
        positions.assignAndTransition(id, PositionAssignments.free(PositionKind.HOUSE, target), 10, new PositionTiming(20));
        positions.tick(11);
        arrived[0] = true;
        positions.tick(12);
        assertNull(positions.transition(id));
        positions.tick(30);
        assertEquals(0, teleports[0]);
        assertEquals(2, publications[0]);
    }

    @Test
    void replacingLockedHouseAssignmentCancelsCorrection() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        PositionRegion house = new PositionRegion(1, 2, 3, 0, 0, 1);
        PositionRegion daySpawn = new PositionRegion(4, 5, 6, 0, 0, 1);
        int[] teleports = {0};
        PlayerMovementPort movement = new PlayerMovementPort() {
            public boolean online(UUID id) { return true; }
            public boolean inside(UUID id, PositionConstraint constraint) { return false; }
            public void rememberValidPosition(UUID id) {}
            public void clearValidPosition(UUID id) {}
            public void restoreLastValidPosition(UUID id, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) { throw new AssertionError("Unexpected hard correction"); }
            public void pullTowardPosition(UUID id, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) {}
            public void teleport(UUID id, PositionRegion target, net.methanium.veiled.position.CorrectionReason reason) { teleports[0]++; }
        };
        PositionController positions = new PositionController(session.config(), movement, ignored -> {});
        positions.assign(player.id(), PositionAssignments.corrective(PositionKind.HOUSE, house));
        positions.tick(100);
        var correction = positions.transition(player.id());

        positions.assign(player.id(), PositionAssignments.free(PositionKind.FREE, daySpawn));

        assertNull(positions.transition(player.id()));
        positions.tick(correction.deadlineTick());
        positions.tick(correction.deadlineTick() + 1);
        positions.tick(correction.deadlineTick() + 2);
        assertEquals(0, teleports[0]);
        assertEquals(PositionAssignments.free(PositionKind.FREE, daySpawn), positions.assignment(player.id()));
        assertNull(positions.transition(player.id()));
    }

    @Test
    void transitionTeleportsAtArrivalDeadlineWithoutMinecraftPlayer() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        player.setConnected(true);
        PositionRegion region = new PositionRegion(1, 2, 3, 0, 0, 1);
        Set<UUID> inside = new HashSet<>();
        int[] publications = {0};
        PlayerMovementPort movement = new PlayerMovementPort() {
            public boolean online(UUID id) { return true; }
            public boolean inside(UUID id, PositionConstraint constraint) { return inside.contains(id); }
            public void rememberValidPosition(UUID id) {}
            public void clearValidPosition(UUID id) {}
            public void restoreLastValidPosition(UUID id, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) { throw new AssertionError("Unexpected hard correction"); }
            public void pullTowardPosition(UUID id, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) {}
            public void teleport(UUID id, PositionRegion target, net.methanium.veiled.position.CorrectionReason reason) { inside.add(id); }
        };
        PositionController positions = new PositionController(session.config(), movement, ignored -> publications[0]++);
        positions.assignAndTransition(player.id(), PositionAssignments.free(PositionKind.HOUSE, region),
            10, new PositionTiming(2));

        assertEquals(1, publications[0]);
        assertFalse(positions.allConnectedPlayersInside(session.players()));
        positions.tick(11);
        assertFalse(inside.contains(player.id()));
        positions.tick(12);
        assertTrue(inside.contains(player.id()));
        assertNull(positions.transition(player.id()));
        positions.tick(15);
        assertTrue(positions.allConnectedPlayersInside(session.players()));
        assertEquals(PositionLockMode.NONE, positions.assignment(player.id()).lockMode());
    }

    @Test
    void lockedPositionCorrectionWaitsForConfiguredGrace() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        player.setConnected(true);
        var builder = net.methanium.veiled.config.model.GameConfigBuilder.from(session.config());
        builder.voterTurnStepTicks = 1;
        builder.positionCorrectionGraceTicks = 3;
        var config = builder.build();
        PositionRegion region = new PositionRegion(1, 2, 3, 0, 0, 1);
        boolean[] teleported = {false};
        PlayerMovementPort movement = new PlayerMovementPort() {
            public boolean online(UUID id) { return true; }
            public boolean inside(UUID id, PositionConstraint constraint) { return teleported[0]; }
            public void rememberValidPosition(UUID id) {}
            public void clearValidPosition(UUID id) {}
            public void restoreLastValidPosition(UUID id, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) { throw new AssertionError("Unexpected hard correction"); }
            public void pullTowardPosition(UUID id, PositionRegion fallback, net.methanium.veiled.position.CorrectionReason reason) {}
            public void teleport(UUID id, PositionRegion target, net.methanium.veiled.position.CorrectionReason reason) { teleported[0] = true; }
        };
        PositionController positions = new PositionController(config, movement, ignored -> {});
        positions.assign(player.id(), PositionAssignments.corrective(PositionKind.HOUSE, region));

        positions.tick(100);
        assertEquals(103, positions.transition(player.id()).deadlineTick());
        positions.tick(102);
        assertFalse(teleported[0]);
        positions.tick(103);
        assertTrue(teleported[0]);
    }
}
