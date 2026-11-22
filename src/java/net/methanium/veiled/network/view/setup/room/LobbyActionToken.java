package net.methanium.veiled.network.view.setup.room;

import java.util.Objects;
import java.util.UUID;

public record LobbyActionToken(UUID roomEpoch, UUID installationId, long preparationGeneration, long actionRevision) {
    public LobbyActionToken {
        Objects.requireNonNull(roomEpoch);
        Objects.requireNonNull(installationId);
        if (preparationGeneration < 0 || actionRevision < 0) throw new IllegalArgumentException("Negative lobby action revision");
    }
}
