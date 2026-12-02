package net.methanium.veiled.game.mechanics.action.effect.life;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.death.rules.*;


import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.rules.LethalAttackScope;

public record LethalRedirectEffect(UUID source, UUID protectedTarget, UUID redirectTarget,
        String abilityId, LethalAttackScope scope) {
    public boolean matches(DeathCause cause, LethalAttempt attempt, UUID currentTarget) {
        return protectedTarget.equals(currentTarget) && attempt.policy().replaceable()
            && scope.matches(cause, attempt);
    }
}
