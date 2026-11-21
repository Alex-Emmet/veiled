package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import net.methanium.veiled.client.network.ClientGameplayOutbox;
import net.methanium.veiled.client.network.ClientItemRequestIds;
import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload;
import net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.client.screen.inventory.InventoryOpeningScreen;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import java.util.UUID;

public final class ClientVeiledInventory {
    private static UUID requestId;
    private static UUID matchId;
    private static InventoryOpeningScreen opening;
    private static VeiledScreen accepted;

    private ClientVeiledInventory() {}

    public static boolean request(Minecraft client) {
        var view = ClientGameState.view();
        UUID nonce = ClientGameplayOutbox.nonce();
        if (view == null || client.player == null || opening != null || nonce == null
                || net.methanium.veiled.client.screen.setup.room.RoomNavigation.required()) return false;
        UUID request = ClientItemRequestIds.create();
        requestId = request;
        matchId = view.matchId();
        opening = new InventoryOpeningScreen(view);
        client.gui.setScreen(opening);
        if (!ClientParticipantRequests.send(Family.INVENTORY_OPEN, new Context.Match(view.matchId()), request,
                new RequestVeiledInventoryPayload(nonce, view.matchId(), request),
                result -> resolved(client, request, result), () -> resolved(client, request, null))) {
            resolved(client, request, null);
            return false;
        }
        return true;
    }

    // An accepted opening completes through acceptScreen; any other outcome ends only its own opening screen.
    private static void resolved(Minecraft client, UUID request, InventoryOperationResultPayload result) {
        if (opening == null || !request.equals(requestId)
                || result != null && result.status() == InventoryOperationResultPayload.Status.COMPLETED) return;
        if (client.gui.screen() == opening) client.gui.setScreen(null);
        clear();
        if (result != null && result.messageKey() != null) {
            net.methanium.veiled.client.hud.ClientUiState.showPopup(net.minecraft.network.chat.Component.translatable(result.messageKey()), 60);
        }
    }

    public static void tick(Minecraft client) {
        if (accepted != null && (client.player == null || client.player.containerMenu != accepted.getMenu())) accepted = null;
    }

    public static void screenChanged(Screen screen) {
        if (opening == null || screen == opening) return;
        ClientParticipantRequests.abandon(Family.INVENTORY_OPEN, new Context.Match(matchId), requestId);
        clear();
    }

    public static boolean acceptScreen(Minecraft client, Screen screen) {
        if (!(screen instanceof VeiledScreen inventory)) return true;
        if (inventory.getMenu().openingRequestId() == null) return true;
        // Returning from a child screen reuses the inventory whose opening we already accepted.
        if (inventory == accepted && client.player != null && client.player.containerMenu == inventory.getMenu()) return true;
        if (opening != null && client.gui.screen() == opening
                && requestId.equals(inventory.getMenu().openingRequestId())) {
            ClientParticipantRequests.complete(matchId, requestId, Family.INVENTORY_OPEN);
            clear();
            accepted = inventory;
            return true;
        }
        // Reject only this response, without closing or replacing the player's newer screen.
        if (client.player != null) {
            var view = ClientGameState.view();
            var key = view == null ? null : inventory.getMenu().menuKey(view.matchId());
            UUID nonce = ClientGameplayOutbox.nonce();
            if (key != null && nonce != null) {
                UUID cancel = ClientItemRequestIds.create();
                ClientParticipantRequests.send(Family.INVENTORY_CANCEL, new Context.Menu(key), cancel,
                    new CancelInventoryOpeningPayload(nonce, cancel, key), result -> {}, () -> {});
            }
            client.player.containerMenu = client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.MenuAccess<?> current
                ? current.getMenu() : client.player.inventoryMenu;
        }
        return false;
    }

    public static void clear() { requestId = null; matchId = null; opening = null; accepted = null; }
}
