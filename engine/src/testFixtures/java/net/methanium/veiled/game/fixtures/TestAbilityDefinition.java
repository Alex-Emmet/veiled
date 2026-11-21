package net.methanium.veiled.game.fixtures;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.*;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

public final class TestAbilityDefinition {
    private TestAbilityDefinition() {}

    public static AbilityDefinition create(String id, String name, String description, AbilityTrigger trigger,
            ActionWindow window, ResolutionTiming timing, ResolutionStep step, OwnerLifePolicy life,
            TargetRule rule, TargetSpec spec, TriggerInteraction interaction) {
        return new AbilityDefinition(id, name, description, trigger, window, timing, step,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, life,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION,
            1, rule, (context, intent, effects) -> true, AbilityAvailability.ALWAYS, spec, interaction,
            PromptVisibility.PRIVATE, ActionVisibility.PRIVATE);
    }
}
