package net.methanium.veiled.server;

import net.methanium.veiled.connection.JoinState;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.setup.*;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WaitingRosterTest {
    @Test
    void undecidedFollowsConnectionState() {
        WaitingRoster roster = new WaitingRoster();
        UUID alice = UUID.randomUUID();
        roster.remember(alice, "Alice");
        assertTrue(roster.participates(alice, true));
        assertFalse(roster.participates(alice, false));
    }

    @Test
    void explicitYesParticipatesOffline() {
        WaitingRoster roster = new WaitingRoster();
        UUID alice = UUID.randomUUID();
        roster.setState(alice, "Alice", JoinState.EXPLICIT_YES);
        assertTrue(roster.participates(alice, true));
        assertTrue(roster.participates(alice, false));
    }

    @Test
    void explicitNoNeverParticipates() {
        WaitingRoster roster = new WaitingRoster();
        UUID alice = UUID.randomUUID();
        roster.setState(alice, "Alice", JoinState.EXPLICIT_NO);
        assertFalse(roster.participates(alice, true));
        assertFalse(roster.participates(alice, false));
    }

    @Test
    void snapshotIncludesOfflineExplicitYes() {
        WaitingRoster roster = new WaitingRoster();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        roster.remember(alice, "Alice");
        roster.setState(bob, "Bob", JoinState.EXPLICIT_YES);
        var snapshot = roster.snapshot(Map.of(alice, "Alice"));
        assertTrue(snapshot.participants().containsAll(java.util.List.of(alice, bob)));
        assertTrue(snapshot.connectedParticipants().contains(alice));
        assertFalse(snapshot.connectedParticipants().contains(bob));
    }

    @Test
    void explicitNoOverridesOnlineState() {
        WaitingRoster roster = new WaitingRoster();
        UUID alice = UUID.randomUUID();
        roster.setState(alice, "Alice", JoinState.EXPLICIT_NO);
        assertFalse(roster.snapshot(Map.of(alice, "Alice")).participants().contains(alice));
    }
}
