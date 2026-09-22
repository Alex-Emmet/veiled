package net.methanium.veiled.game.production;

import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.ResolutionTiming;

public record ActionPolicy(
    ResolutionTiming resolutionTiming,
    ResolutionStep resolutionStep,
    DeliveryTiming deliveryTiming,
    ConsumptionTiming consumptionTiming,
    PendingActionDeathPolicy pendingDeathPolicy
) {
    public static ActionPolicy deferred(ResolutionStep step) {
        return new ActionPolicy(ResolutionTiming.NIGHT_END, step, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_LOCK, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH);
    }

    public static ActionPolicy information() {
        return new ActionPolicy(ResolutionTiming.NIGHT_END, ResolutionStep.INFORMATION,
            DeliveryTiming.NEXT_MORNING, ConsumptionTiming.ON_LOCK,
            PendingActionDeathPolicy.CANCEL_ON_DEATH);
    }
}
