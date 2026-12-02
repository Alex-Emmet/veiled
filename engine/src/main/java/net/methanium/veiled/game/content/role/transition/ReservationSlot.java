package net.methanium.veiled.game.content.role.transition;

import java.util.Objects;
import java.util.UUID;

public record ReservationSlot(UUID recipient, ReservationPurpose purpose, String issuance, int index) {
    public ReservationSlot {
        Objects.requireNonNull(recipient);
        Objects.requireNonNull(purpose);
        if (issuance == null || issuance.isBlank() || index < 0) throw new IllegalArgumentException("Invalid reservation slot");
    }
}
