package net.methanium.veiled.network.receiver.observer;

import net.methanium.veiled.server.item.inventory.*;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.methanium.veiled.network.payload.observer.ObserverGrimoirePayload;
import net.methanium.veiled.network.payload.observer.ObserverMeetingPayload;
import net.methanium.veiled.network.payload.observer.ObserverReferencePayload;

public final class ObserverNetworking {
    private ObserverNetworking() {}
    public static void registerServer() {
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload.TYPE,
            (payload, context) -> context.server().execute(() -> {
                var manager = net.methanium.veiled.server.ServerRuntime.get(context.server());
                var ingress = manager.participantNetwork();
                if (ingress.admit(context.server(), context.player(),
                        net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic.READ)) {
                    ingress.recoverObserver(context.server(), context.player(), manager.session(), payload);
                }
            }));
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload.TYPE,
            (payload, context) -> context.server().execute(() -> openInventory(context.player(), payload)));
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(ObserverReferencePayload.TYPE,
            (payload, context) -> context.server().execute(() -> {
                try { net.methanium.veiled.server.ServerRuntime.get(context.server()).observerReferences().request(context.player(), payload); }
                catch (RuntimeException failure) {
                    net.methanium.veiled.network.VeiledNetworking.sendFailure(context.player(), "observer_reference",
                        new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.action", java.util.List.of("observer_reference")), failure);
                }
            }));
    }
    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload.TYPE,
            net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload.TYPE,
            net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ObserverMeetingPayload.TYPE, ObserverMeetingPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ObserverGrimoirePayload.TYPE, ObserverGrimoirePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ObserverReferencePayload.TYPE, ObserverReferencePayload.CODEC);
    }
    private static void openInventory(net.minecraft.server.level.ServerPlayer player,
            net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload request) {
        var manager = net.methanium.veiled.server.ServerRuntime.get(player.level().getServer());
        if (!manager.observerReferences().validInventory(player, request.roomEpoch(), request.matchId(), request.observerSessionId())) return;
        var data = new net.methanium.veiled.server.item.inventory.ObserverInventoryMenu.OpeningData(request.roomEpoch(),
            request.matchId(), request.observerSessionId(), request.requestId());
        player.openMenu(new net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider<net.methanium.veiled.server.item.inventory.ObserverInventoryMenu.OpeningData>() {
            @Override public net.methanium.veiled.server.item.inventory.ObserverInventoryMenu.OpeningData getScreenOpeningData(
                    net.minecraft.server.level.ServerPlayer recipient) { return data; }
            @Override public net.minecraft.network.chat.Component getDisplayName() {
                return net.minecraft.network.chat.Component.translatable("hud.veiled.observe.title");
            }
            @Override public net.minecraft.world.inventory.AbstractContainerMenu createMenu(int containerId,
                    net.minecraft.world.entity.player.Inventory inventory, net.minecraft.world.entity.player.Player owner) {
                return new net.methanium.veiled.server.item.inventory.ObserverInventoryMenu(containerId, inventory, data);
            }
        });
    }

}
