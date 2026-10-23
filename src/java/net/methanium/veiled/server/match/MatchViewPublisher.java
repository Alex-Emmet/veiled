package net.methanium.veiled.server.match;

import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchViews;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.network.PlayerViewService;
import net.methanium.veiled.network.payload.PublicMatchViewPayload;
import net.methanium.veiled.network.payload.PrivatePlayerViewPayload;
import net.methanium.veiled.network.view.PublicMatchView;
import net.methanium.veiled.network.payload.SessionEndedPayload;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.debug.performance.*;

public final class MatchViewPublisher implements MatchViews {
    private final GameSession session;
    private final MinecraftMatchHost minecraft;
    private final PlayerViewService views = new PlayerViewService();
    private PublicMatchView shared;
    private long revision;
    private long publicSnapshots;
    private long privateSnapshots;
    private final java.util.Map<UUID, Long> deliveredPublic = new java.util.HashMap<>();

    public MatchViewPublisher(GameSession session, MinecraftMatchHost minecraft) {
        this.session = session;
        this.minecraft = minecraft;
    }

    public void publish(UUID playerId) {
        ServerPlayer player = minecraft.player(playerId);
        GamePlayer gamePlayer = session.findPlayer(playerId);
        if (player == null || gamePlayer == null || gamePlayer.role() == null) return;
        if (shared == null) rebuildPublic();
        if (!java.util.Objects.equals(deliveredPublic.get(playerId), shared.revision())) {
            try (var ignored = PerformanceTimer.start(PerformanceStage.NETWORK_PAYLOAD_SEND)) {
                ServerPlayNetworking.send(player, new PublicMatchViewPayload(shared));
            }
            deliveredPublic.put(playerId, shared.revision());
            publicSnapshots++;
        }
        net.methanium.veiled.network.view.PrivatePlayerView privateView;
        try (var ignored = PerformanceTimer.start(PerformanceStage.VIEW_PRIVATE_BUILD)) {
            privateView = views.buildPrivate(session, playerId, ++revision, shared);
        }
        try (var ignored = PerformanceTimer.start(PerformanceStage.NETWORK_PAYLOAD_SEND)) {
            ServerPlayNetworking.send(player, new PrivatePlayerViewPayload(privateView));
        }
        privateSnapshots++;
    }

    public void publishAll() {
        rebuildPublic();
        for (GamePlayer player : session.players()) publish(player.id());
    }

    public void publishObservers(java.util.Collection<ServerPlayer> observers) {
        if (observers.isEmpty()) return;
        if (shared == null || session.currentTick() - shared.sampledTick() >= 20
                || observers.stream().anyMatch(player -> !deliveredPublic.containsKey(player.getUUID()))) rebuildPublic();
        for (ServerPlayer observer : observers) {
            if (java.util.Objects.equals(deliveredPublic.get(observer.getUUID()), shared.revision())) continue;
            ServerPlayNetworking.send(observer, new net.methanium.veiled.network.payload.ObserverMatchViewPayload(shared));
            deliveredPublic.put(observer.getUUID(), shared.revision());
        }
    }

    public void forgetObserver(UUID id) { deliveredPublic.remove(id); }

    public String diagnostics() { return "revision=" + revision + ", public=" + publicSnapshots + ", private=" + privateSnapshots; }

    private void rebuildPublic() {
        try (var ignored = PerformanceTimer.start(PerformanceStage.VIEW_PUBLIC_BUILD)) {
            shared = views.buildPublic(session, ++revision);
        }
    }

    @Override
    public void resynchronize(UUID playerId) {
        rebuildPublic();
        deliveredPublic.remove(playerId);
        publish(playerId);
    }

    public void sessionEnded(UUID playerId) {
        deliveredPublic.remove(playerId);
        ServerPlayer player = minecraft.player(playerId);
        if (player != null) ServerPlayNetworking.send(player, new SessionEndedPayload(session.matchId().value()));
    }
}
