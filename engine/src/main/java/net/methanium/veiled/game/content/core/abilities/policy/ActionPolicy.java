package net.methanium.veiled.game.content.core.abilities.policy;

import net.methanium.veiled.game.content.core.*;

import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy;

public record ActionPolicy(
    ResolutionTiming resolutionTiming,
    ResolutionStep resolutionStep,
    DeliveryTiming deliveryTiming,
    ConsumptionTiming consumptionTiming,
    OwnerLifePolicy ownerLifePolicy,
    PendingActionDeathPolicy pendingDeathPolicy,
    TargetValidationPolicy targetValidationPolicy
) {
    public static ActionPolicy deferred(ResolutionStep step) {
        return new ActionPolicy(ResolutionTiming.NIGHT_END, step, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_LOCK, OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH,
            TargetValidationPolicy.SELECTION_AND_RESOLUTION);
    }

    public static ActionPolicy information() {
        return new ActionPolicy(ResolutionTiming.NIGHT_END, ResolutionStep.INFORMATION,
            DeliveryTiming.NEXT_MORNING, ConsumptionTiming.ON_LOCK,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH,
            TargetValidationPolicy.SELECTION_AND_RESOLUTION);
    }

    public static ActionPolicy lockedInformation() {
        return information().withPendingDeathPolicy(PendingActionDeathPolicy.RESOLVE_AFTER_DEATH)
            .withTargetValidation(TargetValidationPolicy.SELECTION_ONLY);
    }

    public static ActionPolicy lockedDeferred(ResolutionStep step) {
        return deferred(step).withTargetValidation(TargetValidationPolicy.SELECTION_ONLY);
    }

    public static ActionPolicy immediate(ResolutionStep step) {
        return new ActionPolicy(ResolutionTiming.IMMEDIATE, step, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH,
            TargetValidationPolicy.SELECTION_AND_RESOLUTION);
    }

    public static ActionPolicy triggered(ResolutionStep step, OwnerLifePolicy life) {
        return immediate(step).withOwnerLife(life);
    }

    public ActionPolicy withResolutionTiming(ResolutionTiming value) {
        return new ActionPolicy(value, resolutionStep, deliveryTiming, consumptionTiming, ownerLifePolicy, pendingDeathPolicy, targetValidationPolicy);
    }
    public ActionPolicy withResolutionStep(ResolutionStep value) {
        return new ActionPolicy(resolutionTiming, value, deliveryTiming, consumptionTiming, ownerLifePolicy, pendingDeathPolicy, targetValidationPolicy);
    }
    public ActionPolicy withDeliveryTiming(DeliveryTiming value) {
        return new ActionPolicy(resolutionTiming, resolutionStep, value, consumptionTiming, ownerLifePolicy, pendingDeathPolicy, targetValidationPolicy);
    }
    public ActionPolicy withConsumptionTiming(ConsumptionTiming value) {
        return new ActionPolicy(resolutionTiming, resolutionStep, deliveryTiming, value, ownerLifePolicy, pendingDeathPolicy, targetValidationPolicy);
    }
    public ActionPolicy withOwnerLife(OwnerLifePolicy value) {
        return new ActionPolicy(resolutionTiming, resolutionStep, deliveryTiming, consumptionTiming, value, pendingDeathPolicy, targetValidationPolicy);
    }
    public ActionPolicy withPendingDeathPolicy(PendingActionDeathPolicy value) {
        return new ActionPolicy(resolutionTiming, resolutionStep, deliveryTiming, consumptionTiming, ownerLifePolicy, value, targetValidationPolicy);
    }
    public ActionPolicy withTargetValidation(TargetValidationPolicy value) {
        return new ActionPolicy(resolutionTiming, resolutionStep, deliveryTiming, consumptionTiming, ownerLifePolicy, pendingDeathPolicy, value);
    }
}
