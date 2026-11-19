package net.methanium.veiled.server.observer;

import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.network.payload.observer.ObserverReferencePayload;
import net.methanium.veiled.server.match.MinecraftMatchHost;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;

public final class ObserverReferenceService {
    private final ObserverAccessSource access;
    private final Function<UUID, ObserverToolkitService.Binding> bindings;

    public ObserverReferenceService(ObserverAccessSource access, Function<UUID, ObserverToolkitService.Binding> bindings) {
        this.access = access;
        this.bindings = bindings;
    }

    public void request(ServerPlayer player, ObserverReferencePayload request) {
        var frame = access.capture(player);
        if (frame.session() == null || !(frame.session().host() instanceof MinecraftMatchHost host)) return;
        if (!request.open()) {
            if (frame.currentConnection() && frame.entry() != null && frame.roomEpoch().equals(request.roomEpoch())
                    && frame.session().matchId().value().equals(request.matchId())
                    && frame.entry().observerSessionId().equals(request.observerSessionId()))
                host.viewPublisher().observerViews().close(player.getUUID(), request);
            return;
        }
        try {
            ObserverReferenceAccess.requireTool(access, player, request, bindings.apply(player.getUUID()));
        } catch (IllegalArgumentException unavailable) {
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                new net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload(request.matchId(),
                    "error.veiled.observe.reference_unavailable", 60));
            return;
        }
        host.viewPublisher().observerViews().subscribe(player, request);
    }

    public boolean validInventory(ServerPlayer player, UUID roomEpoch, UUID matchId, UUID observerSessionId) {
        var frame = access.capture(player);
        var binding = bindings.apply(player.getUUID());
        if (frame.session() == null || binding == null) return false;
        try {
            var item = frame.session().items().require(binding.itemId());
            ObserverReferenceAccess.requireTool(access, player, new ObserverReferencePayload(roomEpoch, matchId,
                observerSessionId, observerSessionId, item.id(), item.revision(), true), binding);
            return true;
        } catch (IllegalArgumentException unavailable) { return false; }
    }

    public boolean mayUse(ServerPlayer player, InteractionHand hand) {
        var binding = bindings.apply(player.getUUID());
        var frame = access.capture(player);
        if (binding == null || frame.session() == null || frame.entry() == null) return false;
        // Both use paths consume the validated hand; only the subscription packet opens a view.
        if (player.getItemInHand(hand) != player.getInventory().getItem(binding.slot())) return false;
        try {
            var item = frame.session().items().require(binding.itemId());
            ObserverReferenceAccess.requireTool(access, player, new ObserverReferencePayload(frame.roomEpoch(),
                binding.matchId(), binding.observerSessionId(), UUID.randomUUID(), item.id(), item.revision(), true), binding);
            return true;
        } catch (IllegalArgumentException unavailable) { return false; }
    }
}
