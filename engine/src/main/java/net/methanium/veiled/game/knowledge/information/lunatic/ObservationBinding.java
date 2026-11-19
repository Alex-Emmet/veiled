package net.methanium.veiled.game.knowledge.information.lunatic;

import java.util.Objects;
import java.util.UUID;

public record ObservationBinding(UUID id, LunaticEpisode source, UUID observerPlayerId, int createdRound, long createdTick) {
    public ObservationBinding {
        Objects.requireNonNull(id);
        Objects.requireNonNull(source);
        Objects.requireNonNull(observerPlayerId);
        if (source.playerId().equals(observerPlayerId)) throw new IllegalArgumentException("Self observation");
    }
}
