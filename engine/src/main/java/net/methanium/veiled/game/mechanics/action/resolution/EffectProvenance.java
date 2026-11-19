package net.methanium.veiled.game.mechanics.action.resolution;

import java.util.Objects;
import java.util.UUID;

public record EffectProvenance(UUID actor, UUID abilityInstanceId, String abilityId) {
    public EffectProvenance {
        Objects.requireNonNull(actor);
        Objects.requireNonNull(abilityInstanceId);
        Objects.requireNonNull(abilityId);
        if (abilityId.isBlank()) {
            throw new IllegalArgumentException("Effect provenance requires an ability ID");
        }
    }
}
