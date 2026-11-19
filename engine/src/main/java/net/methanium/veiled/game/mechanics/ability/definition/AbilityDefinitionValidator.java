package net.methanium.veiled.game.mechanics.ability.definition;

import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindowRules;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;

public final class AbilityDefinitionValidator {
    private AbilityDefinitionValidator() {}

    public static void validate(AbilityDefinition ability) {
            if (ability.maximumUses() < -1) throw invalid(ability, "maximumUses must be >= -1");
            if (ability.actionWindow() == ActionWindow.NONE
                    && (ability.consumptionTiming() == ConsumptionTiming.ON_SELECTION
                        || ability.consumptionTiming() == ConsumptionTiming.ON_LOCK)) {
                throw invalid(ability, "automatic/triggered abilities cannot consume on selection or lock");
            }
            if (ability.consumptionTiming() == ConsumptionTiming.ON_LOCK) {
                if (ability.actionWindow() != ActionWindow.NIGHT) {
                    throw invalid(ability, "ON_LOCK requires a NIGHT action window");
                }
                if (ability.resolutionTiming() != ResolutionTiming.NIGHT_END
                        && ability.resolutionTiming() != ResolutionTiming.NIGHT_LOCK) {
                    throw invalid(ability, "ON_LOCK requires night resolution");
                }
            }
            if (ActionWindowRules.isDaytime(ability.actionWindow())
                    && ability.resolutionTiming() != ResolutionTiming.IMMEDIATE) {
                throw invalid(ability, "daytime ability cannot resolve at NIGHT_END");
            }
            if (ability.targetSpec().minimumPlayers() < 0
                    || ability.targetSpec().maximumPlayers() < ability.targetSpec().minimumPlayers()) {
                throw invalid(ability, "invalid target player count");
            }
            if (ability.triggerInteraction() != TriggerInteraction.AUTOMATIC
                    && ability.promptTimeoutPolicy() == null) {
                throw invalid(ability, ability.choiceRequirement() == net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.REQUIRED
                    ? "required prompted ability must define timeout behavior"
                    : "prompted ability has no timeout policy");
            }
            if (ability.triggerInteraction() != TriggerInteraction.AUTOMATIC
                    && ability.choiceRequirement() == net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.REQUIRED
                    && !ability.promptTimeoutPolicy().guaranteesDisconnectedRecovery()) {
                throw invalid(ability, "required prompted ability must define disconnect recovery");
            }
            if (ability.triggerInteraction() != TriggerInteraction.AUTOMATIC
                    && ability.choiceRequirement() == net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.REQUIRED
                    && ability.targetSpecResolver() == null
                    && !ability.promptTimeoutPolicy().supportsDisconnectedRecovery(ability.targetSpec().kind())) {
                throw invalid(ability, "disconnect recovery policy does not support target kind "
                    + ability.targetSpec().kind());
            }
            if (ability.trigger() == AbilityTrigger.EACH_NIGHT && ability.actionWindow() != ActionWindow.NONE) {
                throw invalid(ability, "automatic nightly ability must not have an action window");
            }
            if (ability.eventRule() == null || ability.targetRule() == null || ability.effect() == null) {
                throw invalid(ability, "incomplete ability definition");
            }
            if (ability.trigger() == AbilityTrigger.START_OF_GAME && ability.resetPolicy() != UseResetPolicy.NEVER) {
                throw invalid(ability, "starting information cannot reset");
            }
    }

    private static IllegalArgumentException invalid(AbilityDefinition ability, String message) {
        return new IllegalArgumentException("Invalid ability " + ability.id() + ": " + message);
    }
}
