package net.methanium.veiled.client;

import net.methanium.veiled.client.setup.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.network.view.setup.settings.GameSettingsView;

class ClientGameSettingsStateTest {
    @AfterEach void clear() { ClientGameSettingsState.clear(); }
    @Test void olderRevisionCannotReplaceNewerState() {
        var newer = view(10);
        assertTrue(ClientGameSettingsState.update(newer));
        assertFalse(ClientGameSettingsState.update(view(9)));
        assertEquals(newer, ClientGameSettingsState.view());
    }
    @Test void clearingAllowsLowerRevisionFromNewConnection() {
        assertTrue(ClientGameSettingsState.update(view(10)));
        ClientGameSettingsState.clear();
        assertTrue(ClientGameSettingsState.update(view(0)));
        assertEquals(0, ClientGameSettingsState.view().revision());
    }
    private static GameSettingsView view(long revision) { return new GameSettingsView(revision, "test", List.of(), List.of()); }
}
