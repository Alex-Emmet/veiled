package net.methanium.veiled.client.observer;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import java.util.Objects;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.network.ClientGameplayOutbox;
import net.methanium.veiled.client.network.ClientItemRequestIds;
import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;

public final class ClientObserverInventory {
    private static UUID requestId;
    private static UUID matchId;
    private static ObserverInventoryOpeningScreen opening;
    private static int ticks;
    private ClientObserverInventory() {}

    public static boolean request(Minecraft client) {
        UUID nonce = ClientGameplayOutbox.nonce();
        if (opening != null || client.player == null || !ClientAudienceState.inObservedMatch()
                || ClientRoomState.view() == null || ClientAudienceState.matchId() == null
                || ClientAudienceState.observerSessionId() == null || nonce == null) return false;

        UUID request = ClientItemRequestIds.create();
        UUID match = ClientAudienceState.matchId();
        var payload = new RequestObserverInventoryPayload(nonce, ClientRoomState.view().roomEpoch(), match,
            ClientAudienceState.observerSessionId(), request);
        var submission = ClientParticipantRequests.send(Family.OBSERVER_INVENTORY_OPEN, new Context.Match(match), request,
            payload, result -> resolved(client, request, result), () -> resolved(client, request, null));
        if (!submission.submitted()) return false;

        requestId = request;
        matchId = match;
        opening = new ObserverInventoryOpeningScreen();
        ticks = 40;
        client.gui.setScreen(opening);
        return true;
    }

    private static void resolved(Minecraft client, UUID request, InventoryOperationResultPayload result) {
        if (!request.equals(requestId)
                || result != null && result.status() == InventoryOperationResultPayload.Status.COMPLETED) return;
        closeOpening(client);
    }

    private static void closeOpening(Minecraft client) {
        if (client.gui.screen() == opening) client.gui.setScreen(null);
        clear();
    }

    public static void tick(Minecraft client) {
        if (opening != null && --ticks <= 0) closeOpening(client);
    }
    public static void screenChanged(Screen screen) {
        if (opening != null && screen != opening) {
            ClientParticipantRequests.abandon(Family.OBSERVER_INVENTORY_OPEN, new Context.Match(matchId), requestId);
            clear();
        }
    }
    public static void clear() { opening = null; requestId = null; matchId = null; ticks = 0; }

    public static boolean acceptScreen(Minecraft client, Screen screen) {
        if (!(screen instanceof ObserverInventoryScreen inventory)) return true;
        var data = inventory.getMenu().openingData();
        if (opening != null && client.gui.screen() == opening && Objects.equals(requestId, data.requestId())
                && ClientRoomState.view() != null && data.roomEpoch().equals(ClientRoomState.view().roomEpoch())
                && Objects.equals(data.matchId(), ClientAudienceState.matchId())
                && Objects.equals(data.observerSessionId(), ClientAudienceState.observerSessionId())
                && ClientAudienceState.inObservedMatch()) {
            ClientParticipantRequests.complete(matchId, requestId, Family.OBSERVER_INVENTORY_OPEN);
            clear();
            return true;
        }
        if (client.player != null) {
            UUID nonce = ClientGameplayOutbox.nonce();
            if (nonce != null) ClientPlayNetworking.send(new CancelInventoryOpeningPayload(nonce,
                ClientItemRequestIds.create(),
                new net.methanium.veiled.network.payload.inventory.InventoryMenuKey(data.matchId(), data.requestId(),
                    inventory.getMenu().containerId)));
            client.player.containerMenu = client.gui.screen() instanceof MenuAccess<?> current
                ? current.getMenu() : client.player.inventoryMenu;
        }
        return false;
    }
}
