package net.methanium.veiled.game.mechanics.ability.target;

import net.methanium.veiled.game.mechanics.resolution.ExactWork;

@FunctionalInterface
public interface TargetRule {
    boolean valid(TargetValidationContext context, AbilityTarget target);

    default ExactWork<Boolean> beginValidation(TargetValidationContext context, AbilityTarget target) {
        return ExactWork.once(() -> valid(context, target));
    }
}
