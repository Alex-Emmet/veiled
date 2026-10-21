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
        if (shared == null) shared = views.buildPublic(session, ++revision);
        if (!java.util.Objects.equals(deliveredPublic.get(playerId), shared.revision())) {
            ServerPlayNetworking.send(player, new PublicMatchViewPayload(shared));
            deliveredPublic.put(playerId, shared.revision());
            publicSnapshots++;
        }
        ServerPlayNetworking.send(player, new PrivatePlayerViewPayload(views.buildPrivate(session, playerId, ++revision, shared)));
        privateSnapshots++;
    }

    public void publishAll() {
        shared = views.buildPublic(session, ++revision);
        for (GamePlayer player : session.players()) publish(player.id());
    }

    public String diagnostics() { return "revision=" + revision + ", public=" + publicSnapshots + ", private=" + privateSnapshots; }

    @Override
    public void resynchronize(UUID playerId) {
        shared = views.buildPublic(session, ++revision);
        deliveredPublic.remove(playerId);
        publish(playerId);
    }

    public void sessionEnded(UUID playerId) {
        deliveredPublic.remove(playerId);
        ServerPlayer player = minecraft.player(playerId);
        if (player != null) ServerPlayNetworking.send(player, new SessionEndedPayload(session.matchId().value()));
    }
}
