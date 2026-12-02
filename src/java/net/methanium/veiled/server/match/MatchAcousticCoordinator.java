package net.methanium.veiled.server.match;

import java.util.HashMap;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.network.payload.spatial.VoiceMixPayload;
import net.methanium.veiled.server.spatial.PlayerSpatialContexts;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.server.level.ServerPlayer;

public final class MatchAcousticCoordinator {
    private MatchAcousticCoordinator() {}

    public static void publish(UUID room, UUID match, SpatialContextId context, PlayerSpatialContexts contexts,
            SpatialVoiceSnapshot snapshot, long tick) {
        var contribution = snapshot.contributions().get(context);
        if (contribution == null || !contribution.availableForVoice() || !contribution.acoustics().terminal()) return;
        var speakers = snapshot.connections().entrySet().stream()
            .filter(entry -> entry.getKey() instanceof ServerPlayer)
            .sorted(java.util.Comparator.comparing(entry -> entry.getValue().playerId())).toList();
        snapshot.connections().forEach((connection, listener) -> {
            if (!(connection instanceof ServerPlayer player) || listener.status() != SpatialVoiceSnapshot.Status.ACTIVE
                    || !context.equals(listener.contextId()) || !current(contribution, listener)) return;
            var attachment = contexts.current(player);
            if (!contexts.canPublishDependents(player, context, attachment.contextSequence())) return;
            var entries = new HashMap<UUID, VoiceMixPayload.Entry>();
            speakers.forEach(entry -> {
                    var speaker = entry.getValue();
                    if (entries.size() == VoiceMixPayload.MAX_SPEAKERS || !context.equals(speaker.contextId())
                            || !speaker.mayTransmit() || !current(contribution, speaker) || snapshot.muted().contains(speaker.playerId())) return;
                    var mix = contribution.acoustics().mixes().getOrDefault(speaker.playerId(), java.util.Map.of()).get(listener.playerId());
                    if (mix == null || mix.gain() <= 0) return;
                    var position = ((ServerPlayer) entry.getKey()).getEyePosition();
                    entries.put(speaker.playerId(), new VoiceMixPayload.Entry(speaker.epoch(), mix, position.x, position.y, position.z));
                });
            ServerPlayNetworking.send(player, new VoiceMixPayload(room, match, context, attachment.contextSequence(),
                listener.epoch(), tick, entries));
        });
    }

    private static boolean current(SpatialVoiceSnapshot.Contribution contribution, SpatialVoiceSnapshot.Endpoint endpoint) {
        return Long.valueOf(endpoint.epoch()).equals(contribution.epochs().get(endpoint.playerId()));
    }
}
