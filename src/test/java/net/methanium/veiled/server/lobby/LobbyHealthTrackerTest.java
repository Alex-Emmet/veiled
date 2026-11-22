package net.methanium.veiled.server.lobby;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.methanium.veiled.server.lobby.bootstrap.StableLobbyIntentFixture;
import org.junit.jupiter.api.Test;

class LobbyHealthTrackerTest {
    @Test
    void retiredTicksDoNotCountTowardTheNextGenerationsCheckpoint() {
        var tracker = new LobbyHealthTracker(100);
        var installation = UUID.randomUUID();
        var host = StableLobbyIntentFixture.hostContract();
        tracker.begin(installation, 1, host);
        assertTrue(tracker.successfulTick(0).isEmpty());
        assertTrue(tracker.successfulTick(99).isEmpty());
        tracker.retire();
        assertTrue(tracker.successfulTick(100).isEmpty());

        tracker.begin(installation, 2, host);
        assertTrue(tracker.successfulTick(110).isEmpty());
        assertTrue(tracker.successfulTick(209).isEmpty());
        var checkpoint = tracker.successfulTick(210).orElseThrow();
        assertEquals(installation, checkpoint.installationId());
        assertEquals(2, checkpoint.generation());
        assertEquals(100, checkpoint.observedHealthyNanos());
        assertTrue(tracker.successfulTick(220).isEmpty());
    }
}
