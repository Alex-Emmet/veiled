package net.methanium.veiled.server;

import net.methanium.veiled.server.connection.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientReadinessTrackerTest {
    @Test void acknowledgementsRequireCurrentMatchTokenInitializationConnectionRuntimeAndStage() {
        UUID match = UUID.randomUUID(), player = UUID.randomUUID();
        var tracker = new ClientReadinessTracker(match, Set.of(player));
        long token = tracker.request(player);
        assertFalse(tracker.accept(player, UUID.randomUUID(), token, true, true, true, true));
        assertFalse(tracker.accept(UUID.randomUUID(), match, token, true, true, true, true));
        assertFalse(tracker.accept(player, match, token + 1, true, true, true, true));
        assertFalse(tracker.accept(player, match, token, false, true, true, true));
        assertFalse(tracker.accept(player, match, token, true, false, true, true));
        assertFalse(tracker.accept(player, match, token, true, true, false, true));
        assertFalse(tracker.accept(player, match, token, true, true, true, false));
        assertFalse(tracker.acknowledged(player));
        assertTrue(tracker.accept(player, match, token, true, true, true, true));
        assertFalse(tracker.accept(player, match, token, true, true, true, true));
        tracker.forget(player);
        long next = tracker.request(player);
        assertNotEquals(token, next);
        assertFalse(tracker.accept(player, match, token, true, true, true, true));
        assertTrue(tracker.accept(player, match, next, true, true, true, true));
        assertThrows(IllegalArgumentException.class, () -> tracker.request(UUID.randomUUID()));
    }
}
