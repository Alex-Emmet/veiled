package net.methanium.veiled.game.content.role.transition;

import java.util.List;
import java.util.Objects;

public record ReservationRequest(ReservationSlot slot, List<String> candidates) {
    public ReservationRequest {
        Objects.requireNonNull(slot);
        candidates = List.copyOf(candidates);
    }
}
