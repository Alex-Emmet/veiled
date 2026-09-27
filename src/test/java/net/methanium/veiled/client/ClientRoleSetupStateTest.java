package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.network.view.RoleSetupView;

class ClientRoleSetupStateTest {
    @AfterEach
    void clearState() {
        ClientRoleSetupState.clear();
    }

    @Test
    void olderRevisionCannotReplaceNewerState() {
        RoleSetupView newer = view(10);
        RoleSetupView older = view(9);

        assertTrue(ClientRoleSetupState.update(newer));
        assertFalse(ClientRoleSetupState.update(older));
        assertEquals(newer, ClientRoleSetupState.view());
    }

    @Test
    void sameAndNewerRevisionsAreAccepted() {
        RoleSetupView first = view(10);
        RoleSetupView same = view(10);
        RoleSetupView newer = view(11);

        assertTrue(ClientRoleSetupState.update(first));
        assertTrue(ClientRoleSetupState.update(same));
        assertTrue(ClientRoleSetupState.update(newer));
        assertEquals(newer, ClientRoleSetupState.view());
    }

    private static RoleSetupView view(long revision) {
        return new RoleSetupView(revision, "preset", 0, List.of(), List.of(), List.of(), List.of());
    }
}
