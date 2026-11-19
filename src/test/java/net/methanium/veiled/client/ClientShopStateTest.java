package net.methanium.veiled.client;

import net.methanium.veiled.client.session.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ClientShopStateTest {
    @AfterEach void clearState() { ClientShopState.clear(); }

    @Test
    void ignoresOldSnapshotsAndCompletesCommandsIndependentlyOfContent() {
        UUID match = UUID.randomUUID(); UUID request = UUID.randomUUID();
        var newer = new ShopViewPayload(match, new UUID(0, 0), 2, 500, 1, List.of(), List.of());
        var older = new ShopViewPayload(match, request, 1, 400, 1, List.of(), List.of());
        assertTrue(ClientShopState.update(newer));
        assertFalse(ClientShopState.update(older));
        ClientShopState.beginPurchase("camera", request);
        assertFalse(ClientShopState.update(newer));
        assertTrue(ClientShopState.pending("camera"));
        ClientShopState.completeRequest(request);
        assertFalse(ClientShopState.pending("camera"));
        assertEquals(500, ClientShopState.view().coins());
        assertTrue(ClientShopState.update(new ShopViewPayload(match, request, 3, false, 0, 1, List.of(), List.of())));
        assertFalse(ClientShopState.view().available());
        assertTrue(ClientShopState.view().offers().isEmpty());
    }
}
