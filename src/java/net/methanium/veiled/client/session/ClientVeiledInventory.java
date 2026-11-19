package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.client.screen.inventory.InventoryOpeningScreen;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
import java.util.UUID;

public final class ClientVeiledInventory {
    private static int requestTicks;
    private static UUID requestId;
    private static InventoryOpeningScreen opening;
    private static VeiledScreen accepted;

    private ClientVeiledInventory() {}

    public static boolean request(Minecraft client) {
        var view = ClientGameState.view();
        if (view == null || client.player == null || opening != null
                || net.methanium.veiled.client.screen.setup.room.RoomNavigation.required()) return false;
        requestId = UUID.randomUUID();
        opening = new InventoryOpeningScreen(view);
        requestTicks = 40;
        client.gui.setScreen(opening);
        ClientPlayNetworking.send(new RequestVeiledInventoryPayload(view.matchId(), requestId));
        return true;
    }

    public static void tick(Minecraft client) {
        if (accepted != null && (client.player == null || client.player.containerMenu != accepted.getMenu())) accepted = null;
        if (opening != null && --requestTicks <= 0) {
            if (client.gui.screen() == opening) client.gui.setScreen(null);
            clear();
        }
    }

    public static void screenChanged(Screen screen) {
        if (opening != null && screen != opening) clear();
    }

    public static boolean acceptScreen(Minecraft client, Screen screen) {
        if (!(screen instanceof VeiledScreen inventory)) return true;
        if (inventory.getMenu().openingRequestId() == null) return true;
        // Returning from a child screen reuses the inventory whose opening we already accepted.
        if (inventory == accepted && client.player != null && client.player.containerMenu == inventory.getMenu()) return true;
        if (opening != null && client.gui.screen() == opening
                && requestId.equals(inventory.getMenu().openingRequestId())) {
            clear();
            accepted = inventory;
            return true;
        }
        // Reject only this response, without closing or replacing the player's newer screen.
        if (client.player != null) {
            ClientPlayNetworking.send(new net.methanium.veiled.network.payload.inventory.CancelInventoryOpeningPayload(
                inventory.getMenu().containerId, inventory.getMenu().openingRequestId()));
            client.player.containerMenu = client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.MenuAccess<?> current
                ? current.getMenu() : client.player.inventoryMenu;
        }
        return false;
    }

    public static void clear() { requestTicks = 0; requestId = null; opening = null; accepted = null; }
}
