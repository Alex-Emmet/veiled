package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.death.LethalAttackScope;

public record LethalRedirectEffect(UUID source, UUID protectedTarget, UUID redirectTarget,
        String abilityId, LethalAttackScope scope) {
    public boolean matches(DeathCause cause, LethalAttempt attempt, UUID currentTarget) {
        return protectedTarget.equals(currentTarget) && attempt.policy().replaceable()
            && scope.matches(cause, attempt);
    }
}
