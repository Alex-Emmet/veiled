package net.methanium.veiled.game.mechanics.ability.definition;

import net.methanium.veiled.game.mechanics.ability.policy.*;

public record AbilityLifecycleSpec(ResolutionTiming resolutionTiming, ResolutionStep resolutionStep,
        DeliveryTiming deliveryTiming, ConsumptionTiming consumptionTiming, UseResetPolicy resetPolicy,
        int maximumUses, OwnerLifePolicy ownerLifePolicy, PendingActionDeathPolicy pendingDeathPolicy,
        TargetValidationPolicy targetValidationPolicy, DeferredCheckpointPolicy deferredCheckpointPolicy) {
    public AbilityLifecycleSpec { java.util.Objects.requireNonNull(deferredCheckpointPolicy); }
}
