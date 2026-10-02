package net.methanium.veiled.game.action;

import java.util.UUID;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.death.LethalAttackScope;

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
