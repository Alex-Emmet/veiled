package net.methanium.veiled.game.mechanics.action.effect.life;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;


import java.util.UUID;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope;

public record ProtectionEffect(
    UUID source,
    UUID target,
    String abilityId,
    LethalAttackScope scope
) {
    public ProtectionEffect(UUID source, UUID target, String abilityId) {
        this(source, target, abilityId, LethalAttackScope.ANY);
    }

    public boolean blocks(DeathCause cause, LethalAttempt attempt) {
        return scope.matches(cause, attempt);
    }
}
