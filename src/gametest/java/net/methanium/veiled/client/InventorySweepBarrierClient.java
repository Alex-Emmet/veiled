package net.methanium.veiled.client;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.debug.client.NavigationReason;
import net.methanium.veiled.server.InventorySweepBarrier;

public final class InventorySweepBarrierClient implements ClientModInitializer {
    private static volatile long delivered;

    @Override public void onInitializeClient() {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var screen = client.gui.screen();
            net.methanium.veiled.server.ManagedInventorySweepProbe.screenClass(screen == null ? "null" : screen.getClass().getName());
        });
        ClientPlayNetworking.registerGlobalReceiver(InventorySweepBarrier.Payload.TYPE, (payload, context) ->
            context.client().execute(() -> {
                RoomNavigation.reconcile(NavigationReason.RECONCILE);
                delivered = payload.sequence();
            }));
    }

    public static long delivered() { return delivered; }
}
