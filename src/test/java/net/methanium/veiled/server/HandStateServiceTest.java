package net.methanium.veiled.server;

import net.methanium.veiled.game.mechanics.meeting.HandStateService;

import net.methanium.veiled.server.match.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.meeting.HandState;

class HandStateServiceTest {
    @Test
    void clearAllReturnsPreviousStatesAndResetsToDown() {
        HandStateService hands = new HandStateService();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        hands.set(alice, HandState.UP);
        hands.set(bob, HandState.UP);

        Map<UUID, HandState> previous = hands.clearAll();

        assertEquals(Map.of(alice, HandState.UP, bob, HandState.UP), previous);
        assertEquals(HandState.DOWN, hands.get(alice));
        assertEquals(HandState.DOWN, hands.get(bob));
    }

    @Test
    void clearAllOnFreshServiceIsEmpty() {
        HandStateService hands = new HandStateService();

        assertTrue(hands.clearAll().isEmpty());
        assertEquals(HandState.DOWN, hands.get(UUID.randomUUID()));
    }
}
