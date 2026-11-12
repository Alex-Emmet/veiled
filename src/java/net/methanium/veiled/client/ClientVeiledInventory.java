package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.inventory.RequestVeiledInventoryPayload;
import net.methanium.veiled.server.item.VeiledInventoryMenu;
import net.minecraft.client.Minecraft;

public final class ClientVeiledInventory {
    private static int requestTicks;
    private static boolean openBookWhenReady;

    private ClientVeiledInventory() {}

    public static boolean request(Minecraft client) {
        var view = ClientGameState.view();
        if (view == null || client.player == null || requestTicks > 0) return false;
        requestTicks = 40;
        ClientPlayNetworking.send(new RequestVeiledInventoryPayload(view.matchId()));
        return true;
    }

    public static void requestForBook(Minecraft client) {
        if (request(client)) openBookWhenReady = true;
    }

    public static boolean takeBookRequest() {
        boolean requested = openBookWhenReady;
        clear();
        return requested;
    }

    public static void tick(Minecraft client) {
        if (client.player != null && client.player.containerMenu instanceof VeiledInventoryMenu) {
            requestTicks = 0;
        } else if (requestTicks > 0) {
            requestTicks--;
            if (requestTicks == 0) openBookWhenReady = false;
        }
    }

    public static void clear() { requestTicks = 0; openBookWhenReady = false; }
}
