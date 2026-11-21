package net.methanium.veiled.client.observer;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.Objects;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload;
import net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;

public final class ClientObserverInventory {
    private static UUID requestId;
    private static ObserverInventoryOpeningScreen opening;
    private static int ticks;
    private ClientObserverInventory() {}

    public static boolean request(Minecraft client) {
        if (opening != null || client.player == null || !ClientAudienceState.inObservedMatch()
                || ClientRoomState.view() == null || ClientAudienceState.matchId() == null
                || ClientAudienceState.observerSessionId() == null) return false;
        requestId = UUID.randomUUID();
        opening = new ObserverInventoryOpeningScreen();
        ticks = 40;
        client.gui.setScreen(opening);
        ClientPlayNetworking.send(new RequestObserverInventoryPayload(ClientRoomState.view().roomEpoch(),
            ClientAudienceState.matchId(), ClientAudienceState.observerSessionId(), requestId));
        return true;
    }

    public static void tick(Minecraft client) {
        if (opening != null && --ticks <= 0) {
            if (client.gui.screen() == opening) client.gui.setScreen(null);
            clear();
        }
    }
    public static void screenChanged(Screen screen) { if (opening != null && screen != opening) clear(); }
    public static void clear() { opening = null; requestId = null; ticks = 0; }

    public static boolean acceptScreen(Minecraft client, Screen screen) {
        if (!(screen instanceof ObserverInventoryScreen inventory)) return true;
        var data = inventory.getMenu().openingData();
        if (opening != null && client.gui.screen() == opening && Objects.equals(requestId, data.requestId())
                && ClientRoomState.view() != null && data.roomEpoch().equals(ClientRoomState.view().roomEpoch())
                && Objects.equals(data.matchId(), ClientAudienceState.matchId())
                && Objects.equals(data.observerSessionId(), ClientAudienceState.observerSessionId())
                && ClientAudienceState.inObservedMatch()) {
            clear();
            return true;
        }
        if (client.player != null) {
            UUID nonce = net.methanium.veiled.client.network.ClientGameplayOutbox.nonce();
            if (nonce != null) ClientPlayNetworking.send(new CancelInventoryOpeningPayload(nonce,
                net.methanium.veiled.client.network.ClientItemRequestIds.create(),
                new net.methanium.veiled.network.payload.inventory.InventoryMenuKey(data.matchId(), data.requestId(),
                    inventory.getMenu().containerId)));
            client.player.containerMenu = client.gui.screen() instanceof MenuAccess<?> current
                ? current.getMenu() : client.player.inventoryMenu;
        }
        return false;
    }
}
