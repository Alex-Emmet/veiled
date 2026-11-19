package net.methanium.veiled.presentation.recap.model;

import java.util.Objects;
import java.util.UUID;

public record RecapKey(UUID roomEpoch, UUID matchId) {
    public RecapKey { Objects.requireNonNull(roomEpoch); Objects.requireNonNull(matchId); }
}
