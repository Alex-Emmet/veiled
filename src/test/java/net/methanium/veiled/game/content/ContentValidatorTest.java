package net.methanium.veiled.game.content;

import net.methanium.veiled.game.content.ContentValidator;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;

class ContentValidatorTest {
    @Test
    void rejectsImmediateNightLock() {
        assertInvalid(ActionWindow.NIGHT, ResolutionTiming.IMMEDIATE, ConsumptionTiming.ON_LOCK);
    }

    @Test
    void rejectsDaytimeNightEnd() {
        assertInvalid(ActionWindow.FREE_DAY, ResolutionTiming.NIGHT_END, ConsumptionTiming.ON_SELECTION);
        assertInvalid(ActionWindow.OPEN_DAY, ResolutionTiming.NIGHT_END, ConsumptionTiming.ON_SELECTION);
    }

    @Test
    void rejectsAutomaticConsumptionBoundaries() {
        assertInvalid(ActionWindow.NONE, ResolutionTiming.IMMEDIATE, ConsumptionTiming.ON_SELECTION);
        assertInvalid(ActionWindow.NONE, ResolutionTiming.NIGHT_END, ConsumptionTiming.ON_LOCK);
    }

    @Test
    void acceptsDeferredNightLock() {
        assertDoesNotThrow(() -> net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinitionValidator.validate(definition(
            ActionWindow.NIGHT, ResolutionTiming.NIGHT_END, ConsumptionTiming.ON_LOCK)));
    }

    @Test
    void rejectsRequiredPromptWithoutDisconnectRecovery() {
        AbilityDefinition unsafe = new AbilityDefinition("unsafe_prompt", "", "", AbilityTrigger.ON_DEATH,
            ActionWindow.NONE, ResolutionTiming.IMMEDIATE, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_OR_DEAD,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_ONLY, 1,
            (context, target) -> true, (context, intent, effects) -> true, AbilityAvailability.ALWAYS,
            TargetSpec.player(true, false), null, TriggerInteraction.PROMPTED, PromptVisibility.PRIVATE,
            ActionVisibility.PRIVATE, null, ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.WAIT,
            net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy.NO_EFFECT);

        assertThrows(IllegalArgumentException.class, () -> net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinitionValidator.validate(unsafe));
    }

    private static void assertInvalid(ActionWindow window, ResolutionTiming timing, ConsumptionTiming consumption) {
        assertThrows(IllegalArgumentException.class,
            () -> net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinitionValidator.validate(definition(window, timing, consumption)));
    }

    private static AbilityDefinition definition(ActionWindow window, ResolutionTiming timing,
            ConsumptionTiming consumption) {
        return new AbilityDefinition("synthetic", "", "", AbilityTrigger.ACTIVE_NIGHT, window, timing,
            ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE, consumption, UseResetPolicy.NEVER,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.CANCEL_ON_DEATH,
            TargetValidationPolicy.SELECTION_AND_RESOLUTION, 1, (context, target) -> true,
            (context, intent, effects) -> true, AbilityAvailability.ALWAYS, TargetSpec.none(),
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE);
    }
}
