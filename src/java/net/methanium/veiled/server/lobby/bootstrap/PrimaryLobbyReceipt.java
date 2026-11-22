package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

import java.util.Objects;
import java.util.UUID;

public record PrimaryLobbyReceipt(UUID saveOwnerId, UUID installationId, LobbyReleaseIdentity identity,
        String primaryDimension, String verifiedBundleId) {
    public static final String DIMENSION = "minecraft:overworld";

    public PrimaryLobbyReceipt {
        Objects.requireNonNull(saveOwnerId);
        Objects.requireNonNull(installationId);
        Objects.requireNonNull(identity);
        if (!DIMENSION.equals(primaryDimension) || !identity.releaseManifestSha256().equals(verifiedBundleId)) {
            throw new IllegalArgumentException("Invalid primary lobby receipt");
        }
    }
}
