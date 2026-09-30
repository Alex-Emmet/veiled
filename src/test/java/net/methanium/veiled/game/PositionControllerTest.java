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
            public boolean inside(UUID id, PositionRegion target) { return false; }
            public void pullToward(UUID id, PositionRegion target, double strength) { pulls[0]++; }
            public void teleport(UUID id, PositionRegion target) { teleports[0]++; }
        };
        PositionController positions = new PositionController(session.config(), movement, ignored -> {});
        positions.assign(player.id(), new PositionAssignment(PositionKind.HOUSE, house, true));
        positions.tick(100);
        var correction = positions.transition(player.id());

        positions.assign(player.id(), new PositionAssignment(PositionKind.FREE, daySpawn, false));

        assertNull(positions.transition(player.id()));
        positions.tick(correction.graceEndTick());
        positions.tick(correction.pullEndTick() + 1);
        positions.tick(correction.pullEndTick() + 2);
        assertEquals(0, pulls[0]);
        assertEquals(0, teleports[0]);
        assertEquals(new PositionAssignment(PositionKind.FREE, daySpawn, false), positions.assignment(player.id()));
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
            public boolean inside(UUID id, PositionRegion target) { return inside.contains(id); }
            public void pullToward(UUID id, PositionRegion target, double strength) { pulls[0]++; }
            public void teleport(UUID id, PositionRegion target) { inside.add(id); }
        };
        PositionController positions = new PositionController(session.config(), movement, ignored -> publications[0]++);
        positions.assignAndTransition(player.id(), new PositionAssignment(PositionKind.HOUSE, region, false),
            10, new PositionTiming(2, 3));

        assertEquals(1, publications[0]);
        assertFalse(positions.allConnectedPlayersInside(session.players()));
        positions.tick(11);
        assertEquals(0, pulls[0]);
        positions.tick(12);
        assertEquals(1, pulls[0]);
        positions.tick(15);
        assertTrue(positions.allConnectedPlayersInside(session.players()));
        assertTrue(positions.assignment(player.id()).locked());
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
            public boolean inside(UUID id, PositionRegion target) { return teleported[0]; }
            public void pullToward(UUID id, PositionRegion target, double strength) { pulls[0]++; }
            public void teleport(UUID id, PositionRegion target) { teleported[0] = true; }
        };
        PositionController positions = new PositionController(config, movement, ignored -> {});
        positions.assign(player.id(), new PositionAssignment(PositionKind.HOUSE, region, true));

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
