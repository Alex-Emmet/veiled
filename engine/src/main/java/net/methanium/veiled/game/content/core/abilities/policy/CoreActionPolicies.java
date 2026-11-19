package net.methanium.veiled.game.content.core.abilities.policy;

import net.methanium.veiled.game.content.core.*;

import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy;

public final class CoreActionPolicies {
    private CoreActionPolicies() {}

    public static final ActionPolicy LOCKED_INFORMATION = ActionPolicy.information()
        .withPendingDeathPolicy(PendingActionDeathPolicy.RESOLVE_AFTER_DEATH)
        .withTargetValidation(TargetValidationPolicy.SELECTION_ONLY);
    public static final ActionPolicy LOCKED_POST_LETHAL = ActionPolicy.deferred(ResolutionStep.POST_LETHAL)
        .withPendingDeathPolicy(PendingActionDeathPolicy.RESOLVE_AFTER_DEATH)
        .withTargetValidation(TargetValidationPolicy.SELECTION_ONLY);
}
