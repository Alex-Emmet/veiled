package net.methanium.veiled.infrastructure.voice;

import java.util.Set;
import java.util.UUID;

public record VoiceModerationSnapshot(Set<UUID> mutedPlayers) {
    public VoiceModerationSnapshot {
        mutedPlayers = Set.copyOf(mutedPlayers);
    }

    public static VoiceModerationSnapshot empty() {
        return new VoiceModerationSnapshot(Set.of());
    }

    public boolean muted(UUID playerId) {
        return mutedPlayers.contains(playerId);
    }
}
