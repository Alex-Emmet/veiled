package net.methanium.veiled.network.view;

import java.util.Objects;
import java.util.UUID;

public record ReferenceKey(UUID roomEpoch, UUID matchId) {
    public ReferenceKey { Objects.requireNonNull(roomEpoch); Objects.requireNonNull(matchId); }
}
