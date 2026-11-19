package net.methanium.veiled.client.observer;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.observer.ObserverMeetingPayload;

public final class ObserverClientNetworking {
    private ObserverClientNetworking() {}
    public static void register() {
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(net.methanium.veiled.network.payload.observer.ObserverGrimoirePayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientObserverGrimoireState.receive(payload)));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(ClientObserverGrimoireState::tick);
        net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.register((player, level, hand) -> {
            if (!level.isClientSide() || player != net.minecraft.client.Minecraft.getInstance().player)
                return net.minecraft.world.InteractionResult.PASS;
            return ClientObserverGrimoireState.open(player.getItemInHand(hand))
                ? net.minecraft.world.InteractionResult.SUCCESS : net.minecraft.world.InteractionResult.PASS;
        });
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(ObserverMeetingPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientObserverMeetingState.receive(payload)));
    }
}
