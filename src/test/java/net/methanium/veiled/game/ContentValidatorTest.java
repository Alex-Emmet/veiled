package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.ResolutionTiming;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetValidationPolicy;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.UseResetPolicy;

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
        assertDoesNotThrow(() -> ContentValidator.validateAbility(definition(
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
            net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT);

        assertThrows(IllegalArgumentException.class, () -> ContentValidator.validateAbility(unsafe));
    }

    private static void assertInvalid(ActionWindow window, ResolutionTiming timing, ConsumptionTiming consumption) {
        assertThrows(IllegalArgumentException.class,
            () -> ContentValidator.validateAbility(definition(window, timing, consumption)));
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
