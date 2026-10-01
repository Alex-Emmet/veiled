package net.methanium.veiled.game.action;

import java.util.UUID;

/** Private resolution feedback deliberately carries no interfering player or role. */
public record PrivateAbilityFeedback(UUID recipient, Kind kind) {
    public enum Kind { INTERFERED }
    public PrivateAbilityFeedback {
        java.util.Objects.requireNonNull(recipient);
        java.util.Objects.requireNonNull(kind);
    }
}
