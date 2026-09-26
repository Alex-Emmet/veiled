package net.methanium.veiled.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class WaitingRosterTest {
    @Test
    void joiningIsExplicitAndIdempotent() {
        WaitingRoster roster = new WaitingRoster();
        UUID player = UUID.randomUUID();
        assertTrue(roster.join(player));
        assertFalse(roster.join(player));
        assertEquals(List.of(player), roster.members());
    }

    @Test
    void leavingRemovesParticipant() {
        WaitingRoster roster = new WaitingRoster();
        UUID player = UUID.randomUUID();
        roster.join(player);
        assertTrue(roster.leave(player));
        assertFalse(roster.contains(player));
    }

    @Test
    void membershipHasNoConnectionOrGameModeDependency() {
        WaitingRoster roster = new WaitingRoster();
        UUID player = UUID.randomUUID();
        roster.join(player);
        assertTrue(roster.contains(player));
    }
}
