package net.methanium.veiled.infrastructure.persistence;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record WriteIdentity(String scope, UUID operationId, String candidateSha256, Optional<String> expectedPriorSha256) {
    public WriteIdentity {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(candidateSha256);
        Objects.requireNonNull(expectedPriorSha256);
    }
}
