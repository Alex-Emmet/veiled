package net.methanium.veiled.game.ability;

import java.util.UUID;

public record TargetExclusion(UUID player, String reasonTranslationKey) {
    public TargetExclusion {
        java.util.Objects.requireNonNull(player);
        java.util.Objects.requireNonNull(reasonTranslationKey);
    }
}
