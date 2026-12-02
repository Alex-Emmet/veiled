package net.methanium.veiled.network.receiver.observer;

import net.methanium.veiled.server.item.inventory.*;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.methanium.veiled.network.payload.inventory.InventoryOperationResultPayload.Outcome;
import net.methanium.veiled.network.payload.observer.ObserverGrimoirePayload;
import net.methanium.veiled.network.payload.observer.ObserverMeetingPayload;
import net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload;
import net.methanium.veiled.network.receiver.common.ParticipantRequestRoute;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.connection.network.InventoryReplayableHandler;
import net.minecraft.server.level.ServerPlayer;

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
        ParticipantRequestRoute.OBSERVER_INVENTORY_OPEN.registerReplayable(new InventoryReplayableHandler<>(
            RequestObserverInventoryPayload::nonce, RequestObserverInventoryPayload.CODEC,
            (player, request) -> ServerRuntime.get(player.level().getServer()).observerInteractions().capture(player)
                .matches(request.roomEpoch(), request.matchId(), request.observerSessionId()),
            ObserverNetworking::openInventory, InventoryReplayableHandler::sendResult));
    }
    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload.TYPE,
            net.methanium.veiled.network.payload.observer.RequestObserverResynchronizationPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload.TYPE,
            net.methanium.veiled.network.payload.observer.RequestObserverInventoryPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ObserverMeetingPayload.TYPE, ObserverMeetingPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ObserverGrimoirePayload.TYPE, ObserverGrimoirePayload.CODEC);
    }
    private static Outcome openInventory(ServerPlayer player, RequestObserverInventoryPayload request) {
        var manager = ServerRuntime.get(player.level().getServer());
        var data = new net.methanium.veiled.server.item.inventory.ObserverInventoryMenu.OpeningData(request.roomEpoch(),
            request.matchId(), request.observerSessionId(), request.requestId());
        var frame = manager.observerInteractions().capture(player);
        if (!data.matches(frame)
                || player.containerMenu instanceof ObserverInventoryMenu menu && menu.openingData().matches(frame)) {
            return Outcome.STALE;
        }
        var opened = player.openMenu(new net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider<net.methanium.veiled.server.item.inventory.ObserverInventoryMenu.OpeningData>() {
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
        return opened.isPresent() ? Outcome.COMPLETED : Outcome.STALE;
    }

}
