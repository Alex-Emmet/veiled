package net.methanium.veiled.server.hosting.map;

import java.util.HashMap;
import java.util.UUID;
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class HostedMapProgressPublisher {
    private record Delivery(ServerPlayer connection, long revision) {}
    private final MinecraftServer server;
    private final java.util.Map<UUID, Delivery> deliveries = new HashMap<>();
    private long revision;
    private HostedMapProgressPayload last;

    public HostedMapProgressPublisher(MinecraftServer server) { this.server = server; }

    public void publish(HostedMapProgressPayload next, MatchPacketSender packets) {
        if (!next.equals(last)) { last = next; revision++; }
        for (var player : server.getPlayerList().getPlayers()) {
            var sent = deliveries.get(player.getUUID());
            if (sent != null && sent.connection() == player && sent.revision() == revision) continue;
            try {
                packets.send(player, new HostedMapProgressPayload(next.epoch(), revision, next.operation(), next.releaseId(),
                    next.displayName(), next.phase(), next.received(), next.expected(), next.cancellable(), next.error()));
                deliveries.put(player.getUUID(), new Delivery(player, revision));
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.debug("Map progress delivery will retry", failure);
            }
        }
        deliveries.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
    }
}
