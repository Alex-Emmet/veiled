package net.methanium.veiled.game.mechanics.ability.availability;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.status.StatusExpiry;

public record AbilitySuppression(UUID target, int roleGeneration, AbilitySuppressionKind kind, StatusExpiry expiry,
        java.util.Set<UUID> abilityInstanceIds) {
    public AbilitySuppression(UUID target, int roleGeneration, AbilitySuppressionKind kind, StatusExpiry expiry) {
        this(target, roleGeneration, kind, expiry, java.util.Set.of());
    }
    public AbilitySuppression {
        java.util.Objects.requireNonNull(target);
        java.util.Objects.requireNonNull(kind);
        java.util.Objects.requireNonNull(expiry);
        abilityInstanceIds = java.util.Set.copyOf(abilityInstanceIds);
        if (roleGeneration < 0) throw new IllegalArgumentException("Invalid role generation");
        if (expiry == StatusExpiry.AFTER_ROUNDS) {
            throw new IllegalArgumentException("Suppression requires a boundary expiry or PERMANENT");
        }
    }
}
