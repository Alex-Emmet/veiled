package net.methanium.veiled.server;

import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPresence;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerTabPresentationService {
    private final net.minecraft.server.MinecraftServer server;
    private final java.util.function.Supplier<net.methanium.veiled.game.session.state.GameSession> session;
    private final net.methanium.veiled.server.audience.MatchAudienceService observers;
    private final java.util.function.Supplier<UUID> roomEpoch;
    private final java.util.function.Supplier<net.methanium.veiled.server.lifecycle.ActiveMatch> active;
    private Map<UUID, PlayerPresence> published = Map.of();
    private UUID publishedMatch;
    private Map<UUID, UUID> publishedAssociations = Map.of();

    PlayerTabPresentationService(net.minecraft.server.MinecraftServer server,
            java.util.function.Supplier<net.methanium.veiled.game.session.state.GameSession> session,
            net.methanium.veiled.server.audience.MatchAudienceService observers,
            java.util.function.Supplier<UUID> roomEpoch,
            java.util.function.Supplier<net.methanium.veiled.server.lifecycle.ActiveMatch> active) {
        this.server = server; this.session = session; this.observers = observers; this.roomEpoch = roomEpoch; this.active = active;
    }

    public PlayerPresence presence(UUID id) {
        var session = this.session.get();
        if (session != null && session.findPlayer(id) != null)
            return session.presentation().publiclyAlive(id) ? PlayerPresence.LIVING : PlayerPresence.DEAD;
        return observers.find(id).map(entry -> entry.administrative()
            ? PlayerPresence.ADMIN_OBSERVER : PlayerPresence.OBSERVER).orElse(PlayerPresence.LOBBY);
    }

    void publish(boolean force) {
        Map<UUID, PlayerPresence> current = new HashMap<>();
        server.getPlayerList().getPlayers().forEach(player -> current.put(player.getUUID(), presence(player.getUUID())));
        UUID match = session.get() == null ? null : session.get().matchId().value();
        Map<UUID, UUID> associations = new HashMap<>();
        observers.entries().forEach(entry -> associations.put(entry.playerId(), entry.observerSessionId()));
        if (!force && associations.equals(publishedAssociations) && current.equals(published) && java.util.Objects.equals(match, publishedMatch)) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) send(player, current, match);
        published = Map.copyOf(current);
        publishedMatch = match;
        publishedAssociations = Map.copyOf(associations);
    }

    void send(ServerPlayer player) {
        Map<UUID, PlayerPresence> current = new HashMap<>();
        server.getPlayerList().getPlayers().forEach(other -> current.put(other.getUUID(), presence(other.getUUID())));
        send(player, current, session.get() == null ? null : session.get().matchId().value());
    }

    private void send(ServerPlayer player, Map<UUID, PlayerPresence> current, UUID match) {
        var entry = observers.find(player.getUUID()).orElse(null);
        ServerPlayNetworking.send(player, new PlayerPresenceSnapshotPayload(roomEpoch.get(), match,
            match == null ? null : active.get().runtimeMap().level().dimension().identifier(),
            current, entry == null ? null : entry.mode(), entry == null ? null : entry.observerSessionId()));
    }
}
