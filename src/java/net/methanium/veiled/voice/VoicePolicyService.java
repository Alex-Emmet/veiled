package net.methanium.veiled.voice;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.gameplay.VoiceGainSnapshotPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class VoicePolicyService {
    private final MinecraftServer server;
    private final net.methanium.veiled.server.audience.MatchAudienceService audience;
    private final Set<UUID> muted = new HashSet<>();
    private final Map<UUID, Double> administrativeGains = new HashMap<>();
    private UUID defendingSpeaker;
    private double defendingGain = 1.0D;

    public VoicePolicyService(MinecraftServer server) {
        this(server, new net.methanium.veiled.server.audience.MatchAudienceService());
    }

    public VoicePolicyService(MinecraftServer server, net.methanium.veiled.server.audience.MatchAudienceService audience) {
        this.server = server;
        this.audience = audience;
        publishModeration();
    }

    public boolean muted(UUID playerId) {
        return muted.contains(playerId);
    }

    public void setMuted(UUID playerId, boolean muted) {
        if (muted) this.muted.add(playerId);
        else this.muted.remove(playerId);
        publishModeration();
    }

    public double administrativeGain(UUID playerId) {
        return administrativeGains.getOrDefault(playerId, 1.0D);
    }

    public void setAdministrativeGain(UUID playerId, double gain) {
        validateGain(gain);
        if (Double.compare(gain, 1.0D) == 0) administrativeGains.remove(playerId);
        else administrativeGains.put(playerId, gain);
        publishGains();
    }

    public void resetAdministrativeGain(UUID playerId) {
        if (administrativeGains.remove(playerId) != null) publishGains();
    }

    public void setDefendingSpeaker(UUID playerId, double gain) {
        validateGain(gain);
        defendingSpeaker = playerId;
        defendingGain = gain;
        publishGains();
    }

    public void clearDefendingSpeaker() {
        if (defendingSpeaker == null) return;
        defendingSpeaker = null;
        defendingGain = 1.0D;
        publishGains();
    }

    public boolean defending(UUID playerId) {
        return playerId.equals(defendingSpeaker);
    }

    public double effectiveGain(UUID playerId) {
        double gain = administrativeGain(playerId);
        if (playerId.equals(defendingSpeaker)) gain *= defendingGain;
        if (!Double.isFinite(gain)) {
            throw new IllegalStateException("Effective voice gain is not finite for " + playerId);
        }
        return gain;
    }

    public void synchronize(ServerPlayer player) {
        ServerPlayNetworking.send(player, new VoiceGainSnapshotPayload(effectiveGainSnapshot()));
    }

    public void shutdown() {
        muted.clear();
        administrativeGains.clear();
        defendingSpeaker = null;
        defendingGain = 1.0D;
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).mute(Set.of());
    }

    public boolean effectivelyMuted(UUID playerId) { return muted.contains(playerId) || audience.ordinaryObserver(playerId); }

    public void publishModeration() {
        Set<UUID> effective = new HashSet<>(muted);
        audience.entries().stream().filter(entry -> !entry.administrative()).forEach(entry -> effective.add(entry.playerId()));
        VoiceModerationBridge.publish(new VoiceModerationSnapshot(effective));
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).mute(effective);
    }

    private void publishGains() {
        VoiceGainSnapshotPayload payload = new VoiceGainSnapshotPayload(effectiveGainSnapshot());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, payload);
    }

    private Map<UUID, Double> effectiveGainSnapshot() {
        Set<UUID> players = new HashSet<>(administrativeGains.keySet());
        if (defendingSpeaker != null) players.add(defendingSpeaker);
        Map<UUID, Double> result = new HashMap<>();
        for (UUID playerId : players) {
            double gain = effectiveGain(playerId);
            if (Double.compare(gain, 1.0D) != 0) result.put(playerId, gain);
        }
        return Map.copyOf(result);
    }

    private static void validateGain(double gain) {
        if (!Double.isFinite(gain) || gain < 0.0D) {
            throw new IllegalArgumentException("Voice gain must be finite and non-negative.");
        }
    }
}
