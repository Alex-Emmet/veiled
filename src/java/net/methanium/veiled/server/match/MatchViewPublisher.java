package net.methanium.veiled.server.match;

import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchViews;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.network.PlayerViewService;
import net.methanium.veiled.network.payload.GameViewPayload;
import net.methanium.veiled.network.payload.SessionEndedPayload;
import net.minecraft.server.level.ServerPlayer;

public final class MatchViewPublisher implements MatchViews {
    private final GameSession session;
    private final MinecraftMatchHost minecraft;
    private final PlayerViewService views = new PlayerViewService();

    public MatchViewPublisher(GameSession session, MinecraftMatchHost minecraft) {
        this.session = session;
        this.minecraft = minecraft;
    }

    public void publish(UUID playerId) {
        ServerPlayer player = minecraft.player(playerId);
        GamePlayer gamePlayer = session.findPlayer(playerId);
        if (player == null || gamePlayer == null || gamePlayer.role() == null) return;
        ServerPlayNetworking.send(player, new GameViewPayload(views.build(session, playerId)));
    }

    public void publishAll() {
        for (GamePlayer player : session.players()) publish(player.id());
    }

    public void sessionEnded(UUID playerId) {
        ServerPlayer player = minecraft.player(playerId);
        if (player != null) ServerPlayNetworking.send(player, new SessionEndedPayload(session.matchId().value()));
    }
}
