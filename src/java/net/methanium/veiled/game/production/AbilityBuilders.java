package net.methanium.veiled.game.production;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityAvailabilityRule;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityEffect;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.ability.EventRule;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.ResolutionTiming;
import net.methanium.veiled.game.ability.TargetRule;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecResolver;
import net.methanium.veiled.game.ability.TargetValidationPolicy;
import net.methanium.veiled.game.ability.TriggerInteraction;
import net.methanium.veiled.game.ability.UseResetPolicy;

public final class AbilityBuilders {
    private AbilityBuilders() {}

    public static void startInfo(String id, AbilityEffect effect) {
        register(id, AbilityTrigger.START_OF_GAME, ActionWindow.NONE, ResolutionStep.INFORMATION,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER,
            OwnerLifePolicy.ALIVE_ONLY, TargetRules.NONE, AbilityAvailability.ALWAYS, TargetSpec.none(),
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, 1, effect, null);
    }

    public static void nightlyInfo(String id, AbilityAvailabilityRule availability, AbilityEffect effect) {
        register(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, ResolutionStep.INFORMATION,
            DeliveryTiming.NEXT_MORNING, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, TargetRules.NONE, availability, TargetSpec.none(),
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, 1, effect, null);
    }

    public static void nightlyImmediateInfo(String id, AbilityAvailabilityRule availability, AbilityEffect effect) {
        register(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, ResolutionStep.INFORMATION,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, TargetRules.NONE, availability, TargetSpec.none(),
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, 1, effect, null);
    }

    public static void nightlyEvent(String id, EventRule eventRule, ResolutionStep step,
            OwnerLifePolicy life, AbilityEffect effect) {
        nightlyEvent(id, eventRule, step, life, AbilityAvailability.ALWAYS, effect);
    }

    public static void nightlyEvent(String id, EventRule eventRule, ResolutionStep step,
            OwnerLifePolicy life, AbilityAvailabilityRule availability, AbilityEffect effect) {
        register(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, step, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_NIGHT, life, TargetRules.NONE,
            availability, TargetSpec.none(), TriggerInteraction.AUTOMATIC,
            PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, 1, effect, eventRule);
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ResolutionStep step,
            AbilityEffect effect) {
        nightAction(id, targetRule, targetSpec, availability, uses, reset,
            step == ResolutionStep.INFORMATION ? ActionPolicy.information() : ActionPolicy.deferred(step), effect);
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionPolicy policy,
            AbilityEffect effect) {
        register(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, policy.resolutionTiming(),
            policy.resolutionStep(), policy.deliveryTiming(), policy.consumptionTiming(), reset,
            OwnerLifePolicy.ALIVE_ONLY, policy.pendingDeathPolicy(), targetRule, availability, targetSpec,
            null, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            uses, effect, null);
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            TargetSpecResolver targetSpecResolver, AbilityAvailabilityRule availability, int uses,
            UseResetPolicy reset, ResolutionStep step, AbilityEffect effect) {
        nightAction(id, targetRule, targetSpec, targetSpecResolver, availability, uses, reset,
            step == ResolutionStep.INFORMATION ? ActionPolicy.information() : ActionPolicy.deferred(step), effect);
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            TargetSpecResolver targetSpecResolver, AbilityAvailabilityRule availability, int uses,
            UseResetPolicy reset, ActionPolicy policy, AbilityEffect effect) {
        register(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, policy.resolutionTiming(),
            policy.resolutionStep(), policy.deliveryTiming(), policy.consumptionTiming(), reset,
            OwnerLifePolicy.ALIVE_ONLY, policy.pendingDeathPolicy(), targetRule, availability, targetSpec,
            targetSpecResolver, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            uses, effect, null);
    }

    public static void dayAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            AbilityEffect effect) {
        register(id, AbilityTrigger.ACTIVE_DAY, ActionWindow.FREE_DAY, ResolutionStep.CONTROL,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, reset, OwnerLifePolicy.ALIVE_ONLY,
            targetRule, availability, targetSpec, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            visibility, uses, effect, null);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, AbilityEffect effect) {
        eventTrigger(id, trigger, eventRule, targetRule, targetSpec, life, interaction,
            promptVisibility, ActionVisibility.PRIVATE, effect);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility actionVisibility, AbilityEffect effect) {
        register(id, trigger, ActionWindow.NONE, ResolutionStep.DEATH_EFFECTS, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, life, targetRule, AbilityAvailability.ALWAYS,
            targetSpec, interaction, promptVisibility, actionVisibility, 1, effect, eventRule);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            OwnerLifePolicy life, int uses, UseResetPolicy reset, AbilityEffect effect) {
        register(id, trigger, ActionWindow.NONE, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, reset, life, TargetRules.NONE, AbilityAvailability.ALWAYS,
            TargetSpec.none(), TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            uses, effect, eventRule);
    }

    public static void register(String id, AbilityTrigger trigger, ActionWindow window, ResolutionStep step,
            DeliveryTiming delivery, ConsumptionTiming consumption, UseResetPolicy reset, OwnerLifePolicy life,
            TargetRule rule, AbilityAvailabilityRule availability, TargetSpec spec, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility visibility, int uses, AbilityEffect effect,
            EventRule eventRule) {
        register(id, trigger, window, ResolutionTiming.IMMEDIATE, step, delivery, consumption, reset,
            life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, rule, availability, spec, null,
            interaction, promptVisibility, visibility, uses, effect, eventRule);
    }

    private static void register(String id, AbilityTrigger trigger, ActionWindow window, ResolutionTiming timing,
            ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption, UseResetPolicy reset,
            OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath,
            TargetRule rule, AbilityAvailabilityRule availability, TargetSpec spec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction interaction, PromptVisibility promptVisibility, ActionVisibility visibility, int uses,
            AbilityEffect effect, EventRule eventRule) {
        AbilityRegistry.register(new AbilityDefinition(id, "ability.veiled." + id + ".name",
            "ability.veiled." + id + ".description", trigger, window, timing,
            step, delivery, consumption, reset, life, pendingDeath,
            TargetValidationPolicy.SELECTION_AND_RESOLUTION, uses, rule, effect, availability, spec,
            targetSpecResolver, interaction, promptVisibility, visibility, eventRule));
    }
}
