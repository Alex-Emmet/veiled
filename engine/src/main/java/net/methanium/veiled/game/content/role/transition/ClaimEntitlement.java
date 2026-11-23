package net.methanium.veiled.game.content.role.transition;

import java.util.Objects;
import java.util.UUID;

public record ClaimEntitlement(UUID recipient, ClaimPurpose purpose, String issuance) {
    public ClaimEntitlement {
        Objects.requireNonNull(recipient);
        Objects.requireNonNull(purpose);
        if (issuance == null || issuance.isBlank()) throw new IllegalArgumentException("Missing claim issuance");
    }
}
