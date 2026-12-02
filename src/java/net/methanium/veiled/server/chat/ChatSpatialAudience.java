package net.methanium.veiled.server.chat;

import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;

public final class ChatSpatialAudience {
    private ChatSpatialAudience() {}

    public static boolean mayHear(SpatialVoiceSnapshot snapshot, Object speakerConnection, Object listenerConnection) {
        var from = snapshot.endpoint(speakerConnection);
        var to = snapshot.endpoint(listenerConnection);
        if (from == null || to == null || from.status() != SpatialVoiceSnapshot.Status.ACTIVE
                || to.status() != SpatialVoiceSnapshot.Status.ACTIVE || from.contextId() == null
                || !from.contextId().equals(to.contextId())) return false;
        var contribution = snapshot.contributions().get(from.contextId());
        if (contribution == null || !contribution.fresh()
                || !Long.valueOf(from.epoch()).equals(contribution.epochs().get(from.playerId()))
                || !Long.valueOf(to.epoch()).equals(contribution.epochs().get(to.playerId()))) return false;
        return contribution.acoustics().canHear(from.playerId(), to.playerId());
    }
}
