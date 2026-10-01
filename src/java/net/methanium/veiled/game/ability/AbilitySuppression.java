package net.methanium.veiled.game.ability;

import java.util.UUID;
import net.methanium.veiled.game.status.StatusExpiry;

public record AbilitySuppression(UUID target, int roleGeneration, AbilitySuppressionKind kind, StatusExpiry expiry) {
    public AbilitySuppression {
        java.util.Objects.requireNonNull(target);
        java.util.Objects.requireNonNull(kind);
        java.util.Objects.requireNonNull(expiry);
        if (roleGeneration < 0) throw new IllegalArgumentException("Invalid role generation");
        if (expiry == StatusExpiry.AFTER_ROUNDS) {
            throw new IllegalArgumentException("Suppression requires a boundary expiry or PERMANENT");
        }
    }
}
