package net.methanium.veiled.server;

import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.match.PlayerPresenceSnapshotPayload;
import net.methanium.veiled.network.view.PlayerPresence;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerTabPresentationService {
    private final GameManager manager;
    private Map<UUID, PlayerPresence> published = Map.of();
    private UUID publishedMatch;

    PlayerTabPresentationService(GameManager manager) { this.manager = manager; }

    public PlayerPresence presence(UUID id) {
        var session = manager.session();
        if (session != null && session.findPlayer(id) != null)
            return session.presentation().publiclyAlive(id) ? PlayerPresence.LIVING : PlayerPresence.DEAD;
        return manager.observers().find(id).map(entry -> entry.administrative()
            ? PlayerPresence.ADMIN_OBSERVER : PlayerPresence.OBSERVER).orElse(PlayerPresence.LOBBY);
    }

    void publish(boolean force) {
        Map<UUID, PlayerPresence> current = new HashMap<>();
        manager.server.getPlayerList().getPlayers().forEach(player -> current.put(player.getUUID(), presence(player.getUUID())));
        UUID match = manager.session() == null ? null : manager.session().matchId().value();
        if (!force && current.equals(published) && java.util.Objects.equals(match, publishedMatch)) return;
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) send(player, current, match);
        published = Map.copyOf(current);
        publishedMatch = match;
    }

    void send(ServerPlayer player) {
        Map<UUID, PlayerPresence> current = new HashMap<>();
        manager.server.getPlayerList().getPlayers().forEach(other -> current.put(other.getUUID(), presence(other.getUUID())));
        send(player, current, manager.session() == null ? null : manager.session().matchId().value());
    }

    private void send(ServerPlayer player, Map<UUID, PlayerPresence> current, UUID match) {
        var entry = manager.observers().find(player.getUUID()).orElse(null);
        ServerPlayNetworking.send(player, new PlayerPresenceSnapshotPayload(match,
            match == null ? null : manager.startup.activeMatch.runtimeMap().level().dimension().identifier(),
            current, entry == null ? null : entry.mode()));
    }
}
