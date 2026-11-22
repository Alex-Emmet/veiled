package net.methanium.veiled.server.lobby;

import java.util.Objects;
import java.util.UUID;

public record LobbyHealthCheckpoint(UUID installationId, long generation, int policyRevision,
        long observedHealthyNanos, long requiredHealthyNanos, PrimaryLobbyHostContract hostValidation) {
    public static final int POLICY_REVISION = 1;

    public LobbyHealthCheckpoint {
        Objects.requireNonNull(installationId);
        Objects.requireNonNull(hostValidation);
        if (generation <= 0 || policyRevision != POLICY_REVISION || requiredHealthyNanos <= 0
                || observedHealthyNanos < requiredHealthyNanos) {
            throw new IllegalArgumentException("Invalid primary lobby health checkpoint");
        }
    }
}
