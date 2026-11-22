package net.methanium.veiled.server.lobby.bootstrap;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;

record StableLobbyReceipt(PrimaryLobbyReceipt installation, UUID operationId, long generation,
        int policyRevision, long requiredHealthyNanos,
        PrimaryLobbyHostContract hostValidation) {
    StableLobbyReceipt {
        Objects.requireNonNull(installation);
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(hostValidation);
        if (generation < 1 || policyRevision <= 0 || requiredHealthyNanos <= 0) {
            throw new IllegalArgumentException("Invalid durable primary lobby health policy");
        }
    }
}
