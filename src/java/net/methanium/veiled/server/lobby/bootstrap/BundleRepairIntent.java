package net.methanium.veiled.server.lobby.bootstrap;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

record BundleRepairIntent(UUID saveOwnerId, UUID operationId, LobbyReleaseIdentity identity,
        String priorTreeDigest, Phase phase) {
    enum Phase { COPYING, VERIFIED, REPLACE_INTENT, PUBLISHED, COMPLETE }

    BundleRepairIntent {
        Objects.requireNonNull(saveOwnerId);
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(identity);
        Objects.requireNonNull(phase);
        if (priorTreeDigest != null && !PrimaryLobbyFiles.isDigest(priorTreeDigest)) {
            throw new IllegalArgumentException("Invalid prior bundle digest");
        }
    }

    BundleRepairIntent phase(Phase next) {
        return new BundleRepairIntent(saveOwnerId, operationId, identity, priorTreeDigest, next);
    }
}
