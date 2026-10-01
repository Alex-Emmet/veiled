package net.methanium.veiled.game.core;

import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.TargetValidationPolicy;

final class CoreActionPolicies {
    private CoreActionPolicies() {}

    static final ActionPolicy LOCKED_INFORMATION = ActionPolicy.information()
        .withPendingDeathPolicy(PendingActionDeathPolicy.RESOLVE_AFTER_DEATH)
        .withTargetValidation(TargetValidationPolicy.SELECTION_ONLY);
    static final ActionPolicy LOCKED_POST_LETHAL = ActionPolicy.deferred(ResolutionStep.POST_LETHAL)
        .withPendingDeathPolicy(PendingActionDeathPolicy.RESOLVE_AFTER_DEATH)
        .withTargetValidation(TargetValidationPolicy.SELECTION_ONLY);
}
