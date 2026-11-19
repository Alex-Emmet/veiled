package net.methanium.veiled.client;

import net.methanium.veiled.client.setup.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.network.view.setup.roster.RosterSetupView;

class ClientRosterSetupStateTest {
    @AfterEach
    void clearState() {
        ClientRosterSetupState.clear();
    }

    @Test
    void olderRevisionCannotReplaceNewerState() {
        RosterSetupView newer = view(10);
        RosterSetupView older = view(9);

        assertTrue(ClientRosterSetupState.update(newer));
        assertFalse(ClientRosterSetupState.update(older));
        assertEquals(newer, ClientRosterSetupState.view());
    }

    @Test
    void unchangedSnapshotsAreIgnoredAndNewerRevisionsAreAccepted() {
        RosterSetupView first = view(10);
        RosterSetupView same = view(10);
        RosterSetupView newer = view(11);

        assertTrue(ClientRosterSetupState.update(first));
        assertFalse(ClientRosterSetupState.update(same));
        assertTrue(ClientRosterSetupState.update(newer));
        assertEquals(newer, ClientRosterSetupState.view());
    }

    private static RosterSetupView view(long revision) {
        return new RosterSetupView(revision, "preset", 0, List.of(), List.of(), List.of(), List.of());
    }
}
