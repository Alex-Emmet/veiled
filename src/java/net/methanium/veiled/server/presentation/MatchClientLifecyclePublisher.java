package net.methanium.veiled.server.presentation;

import net.methanium.veiled.server.*;

import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MatchClientLifecyclePublisher {
    private static final long LIFECYCLE_REFRESH_TICKS = 100L;
    private final MinecraftServer server;
    private final MatchPacketSender send;
    private final Consumer<UUID> retainResultReference;
    private long lifecycleRevision;
    private long lastLifecycleBroadcastTick = Long.MIN_VALUE;
    private net.methanium.veiled.network.payload.match.MatchClientLifecycle publishedLifecycle =
        net.methanium.veiled.network.payload.match.MatchClientLifecycle.WAITING;
    private UUID lifecycleMatchId;

    public MatchClientLifecyclePublisher(MinecraftServer server, MatchPacketSender send, Consumer<UUID> retainResultReference) {
        this.server = server;
        this.send = send;
        this.retainResultReference = retainResultReference;
    }

    public void publish(net.methanium.veiled.network.payload.match.MatchClientLifecycle lifecycle, UUID matchId) {
        boolean changed = publishedLifecycle != lifecycle || !java.util.Objects.equals(lifecycleMatchId, matchId);
        if (changed) {
            publishedLifecycle = lifecycle;
            lifecycleMatchId = matchId;
            lifecycleRevision++;
        }
        long tick = server.getTickCount();
        boolean refreshDue = lastLifecycleBroadcastTick == Long.MIN_VALUE
            || tick - lastLifecycleBroadcastTick >= LIFECYCLE_REFRESH_TICKS;
        if (!changed && !refreshDue) return;
        var payload = new net.methanium.veiled.network.payload.match.MatchLifecyclePayload(
            matchId, lifecycleRevision, lifecycle);
        for (var player : server.getPlayerList().getPlayers()) {
            try { send.send(player, payload); }
            catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Lifecycle revision {} could not be sent to {}",
                    lifecycleRevision, player.getUUID(), failure);
            }
        }
        lastLifecycleBroadcastTick = tick;
    }

    public void send(ServerPlayer player) {
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
            new net.methanium.veiled.network.payload.match.MatchLifecyclePayload(
                lifecycleMatchId, lifecycleRevision, publishedLifecycle));
    }

    public UUID matchId() { return lifecycleMatchId; }
    public void recordEndedMatch(UUID matchId) {
        retainResultReference.accept(matchId);
        if (!java.util.Objects.equals(lifecycleMatchId, matchId)) {
            lifecycleMatchId = matchId;
            lifecycleRevision++;
        }
        lastLifecycleBroadcastTick = Long.MIN_VALUE;
    }
}
