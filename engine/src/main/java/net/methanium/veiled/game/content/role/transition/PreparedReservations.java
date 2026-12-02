package net.methanium.veiled.game.content.role.transition;

import java.util.Map;

public record PreparedReservations(long revision, Map<ReservationSlot, String> assignments,
        Map<ClaimEntitlement, ClaimBundle> bundles) {
    public PreparedReservations {
        assignments = Map.copyOf(assignments);
        bundles = Map.copyOf(bundles);
    }
}
