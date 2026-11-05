package net.methanium.veiled.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.ShopViewPayload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ClientShopStateTest {
    @AfterEach void clearState() { ClientShopState.clear(); }

    @Test
    void ignoresOldSnapshotsAndCorrelatesOpeningIntent() {
        UUID match = UUID.randomUUID(); UUID request = UUID.randomUUID();
        var newer = new ShopViewPayload(match, new UUID(0, 0), 2, 500, 1, List.of(), List.of());
        var older = new ShopViewPayload(match, request, 1, 400, 1, List.of(), List.of());
        assertTrue(ClientShopState.update(newer));
        assertFalse(ClientShopState.update(older));
        ClientShopState.beginOpen(match, request);
        assertFalse(ClientShopState.consumeOpen(match, UUID.randomUUID()));
        assertTrue(ClientShopState.consumeOpen(match, request));
        assertFalse(ClientShopState.consumeOpen(match, request));
    }
}
