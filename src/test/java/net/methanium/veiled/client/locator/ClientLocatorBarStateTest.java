package net.methanium.veiled.client.locator;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.network.payload.gameplay.spatial.LocatorPresentationPayload;
import org.junit.jupiter.api.Test;

class ClientLocatorBarStateTest {
    @Test void onlyTheCurrentMatchEndClearsPresentation() {
        var id = UUID.randomUUID();
        try {
            ClientLocatorBarState.receive(new LocatorPresentationPayload(id, LocatorBarMode.HEADS, 200));
            ClientLocatorBarState.ended(UUID.randomUUID());
            assertEquals(LocatorBarMode.HEADS, ClientLocatorBarState.presentation().mode());
            ClientLocatorBarState.ended(id);
            assertNull(ClientLocatorBarState.presentation());
            ClientLocatorBarState.receive(new LocatorPresentationPayload(UUID.randomUUID(), LocatorBarMode.OFF, 100));
            ClientLocatorBarState.clear();
            assertNull(ClientLocatorBarState.presentation());
        } finally { ClientLocatorBarState.clear(); }
    }
}
