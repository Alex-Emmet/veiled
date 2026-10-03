package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;
import net.methanium.veiled.position.PositionAssignment;
import net.methanium.veiled.position.PositionController;
import net.methanium.veiled.position.PositionTiming;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionConstraint;
import net.methanium.veiled.position.PositionLockMode;

class PositionControllerTest {
    @Test
    void replacingLockedHouseAssignmentCancelsCorrection() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        PositionRegion house = new PositionRegion(1, 2, 3, 0, 0, 1);
        PositionRegion daySpawn = new PositionRegion(4, 5, 6, 0, 0, 1);
        int[] pulls = {0};
        int[] teleports = {0};
        PlayerMovementPort movement = new PlayerMovementPort() {
            public boolean online(UUID id) { return true; }
            public boolean inside(UUID id, PositionConstraint constraint) { return false; }
            public void rememberValidPosition(UUID id) {}
            public void clearValidPosition(UUID id) {}
            public void restoreLastValidPosition(UUID id, PositionRegion fallback) { throw new AssertionError("Unexpected hard correction"); }
            public void pullToward(UUID id, PositionRegion target, double strength) { pulls[0]++; }
            public void teleport(UUID id, PositionRegion target) { teleports[0]++; }
        };
        PositionController positions = new PositionController(session.config(), movement, ignored -> {});
        positions.assign(player.id(), PositionAssignments.corrective(PositionKind.HOUSE, house));
        positions.tick(100);
        var correction = positions.transition(player.id());

        positions.assign(player.id(), PositionAssignments.free(PositionKind.FREE, daySpawn));

        assertNull(positions.transition(player.id()));
        positions.tick(correction.graceEndTick());
        positions.tick(correction.pullEndTick() + 1);
        positions.tick(correction.pullEndTick() + 2);
        assertEquals(0, pulls[0]);
        assertEquals(0, teleports[0]);
        assertEquals(PositionAssignments.free(PositionKind.FREE, daySpawn), positions.assignment(player.id()));
        assertNull(positions.transition(player.id()));
    }

    @Test
    void transitionPullsThenTeleportsWithoutMinecraftPlayer() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        player.setConnected(true);
        PositionRegion region = new PositionRegion(1, 2, 3, 0, 0, 1);
        Set<UUID> inside = new HashSet<>();
        int[] pulls = {0};
        int[] publications = {0};
        PlayerMovementPort movement = new PlayerMovementPort() {
            public boolean online(UUID id) { return true; }
            public boolean inside(UUID id, PositionConstraint constraint) { return inside.contains(id); }
            public void rememberValidPosition(UUID id) {}
            public void clearValidPosition(UUID id) {}
            public void restoreLastValidPosition(UUID id, PositionRegion fallback) { throw new AssertionError("Unexpected hard correction"); }
            public void pullToward(UUID id, PositionRegion target, double strength) { pulls[0]++; }
            public void teleport(UUID id, PositionRegion target) { inside.add(id); }
        };
        PositionController positions = new PositionController(session.config(), movement, ignored -> publications[0]++);
        positions.assignAndTransition(player.id(), PositionAssignments.free(PositionKind.HOUSE, region),
            10, new PositionTiming(2, 3));

        assertEquals(1, publications[0]);
        assertFalse(positions.allConnectedPlayersInside(session.players()));
        positions.tick(11);
        assertEquals(0, pulls[0]);
        positions.tick(12);
        assertEquals(1, pulls[0]);
        positions.tick(15);
        assertTrue(positions.allConnectedPlayersInside(session.players()));
        assertEquals(PositionLockMode.NONE, positions.assignment(player.id()).lockMode());
    }

    @Test
    void lockedPositionCorrectionWaitsForConfiguredGrace() {
        GameSession session = TestSessionFactory.create(1);
        var player = session.players().getFirst();
        player.setConnected(true);
        var builder = net.methanium.veiled.config.GameConfigBuilder.from(session.config());
        builder.voterTurnStepTicks = 1;
        builder.positionCorrectionGraceTicks = 3;
        builder.positionPullTicks = 2;
        var config = builder.build();
        PositionRegion region = new PositionRegion(1, 2, 3, 0, 0, 1);
        int[] pulls = {0};
        boolean[] teleported = {false};
        PlayerMovementPort movement = new PlayerMovementPort() {
            public boolean online(UUID id) { return true; }
            public boolean inside(UUID id, PositionConstraint constraint) { return teleported[0]; }
            public void rememberValidPosition(UUID id) {}
            public void clearValidPosition(UUID id) {}
            public void restoreLastValidPosition(UUID id, PositionRegion fallback) { throw new AssertionError("Unexpected hard correction"); }
            public void pullToward(UUID id, PositionRegion target, double strength) { pulls[0]++; }
            public void teleport(UUID id, PositionRegion target) { teleported[0] = true; }
        };
        PositionController positions = new PositionController(config, movement, ignored -> {});
        positions.assign(player.id(), PositionAssignments.corrective(PositionKind.HOUSE, region));

        positions.tick(100);
        assertEquals(103, positions.transition(player.id()).graceEndTick());
        positions.tick(102);
        assertEquals(0, pulls[0]);
        positions.tick(103);
        assertEquals(1, pulls[0]);
        positions.tick(105);
        assertTrue(teleported[0]);
    }
}
