package net.methanium.veiled.game.mechanics.ability.target;

import java.util.UUID;

public record TargetExclusion(UUID player, String reasonTranslationKey) {
    public TargetExclusion {
        java.util.Objects.requireNonNull(player);
        java.util.Objects.requireNonNull(reasonTranslationKey);
    }
}
