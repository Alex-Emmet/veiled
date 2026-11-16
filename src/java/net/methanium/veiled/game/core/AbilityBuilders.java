package net.methanium.veiled.game.core;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityAvailabilityRule;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityEffect;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ActionWindowRules;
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
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicy;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;

public final class AbilityBuilders {
    private AbilityBuilders() {}

    public static void startInfo(String id, AbilityEffect effect) {
        register(id, AbilityTrigger.START_OF_GAME, ActionWindow.NONE, ResolutionStep.INFORMATION,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER,
            OwnerLifePolicy.ALIVE_ONLY, TargetRules.NONE, AbilityAvailability.ALWAYS, TargetSpec.none(),
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, 1, effect, null);
    }

    public static void startInfo(String id, DysfunctionPolicy policy, AbilityEffect effect) {
        register(id, AbilityTrigger.START_OF_GAME, ActionWindow.NONE, ResolutionTiming.IMMEDIATE,
            ResolutionStep.INFORMATION, DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetRules.NONE,
            AbilityAvailability.ALWAYS, TargetSpec.none(), null, TriggerInteraction.AUTOMATIC,
            PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, 1, effect, null, policy);
    }

    public static void nightlyInfo(String id, AbilityAvailabilityRule availability, AbilityEffect effect) {
        register(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, ResolutionStep.INFORMATION,
            DeliveryTiming.NEXT_MORNING, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, TargetRules.NONE, availability, TargetSpec.none(),
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, 1, effect, null);
    }

    public static void nightlyInfo(String id, AbilityAvailabilityRule availability, DysfunctionPolicy policy, AbilityEffect effect) {
        register(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, ResolutionTiming.IMMEDIATE,
            ResolutionStep.INFORMATION, DeliveryTiming.NEXT_MORNING, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetRules.NONE, availability,
            TargetSpec.none(), null, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            1, effect, null, policy);
    }

    public static void nightlyImmediateInfo(String id, AbilityAvailabilityRule availability, AbilityEffect effect) {
        register(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, ResolutionStep.INFORMATION,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, TargetRules.NONE, availability, TargetSpec.none(),
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, 1, effect, null);
    }

    public static void nightlyImmediateInfo(String id, AbilityAvailabilityRule availability, DysfunctionPolicy policy, AbilityEffect effect) {
        register(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, ResolutionTiming.IMMEDIATE,
            ResolutionStep.INFORMATION, DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.EACH_NIGHT,
            OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetRules.NONE, availability,
            TargetSpec.none(), null, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            1, effect, null, policy);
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

    public static void requiredNightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ResolutionStep step,
            AbilityEffect effect) {
        requiredNightAction(id, targetRule, targetSpec, availability, uses, reset, step,
            DysfunctionPolicy.NO_EFFECT, effect);
    }

    public static void requiredNightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ResolutionStep step,
            DysfunctionPolicy dysfunctionPolicy, AbilityEffect effect) {
        ActionPolicy action = step == ResolutionStep.INFORMATION ? ActionPolicy.information() : ActionPolicy.deferred(step);
        register(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, action.resolutionTiming(), action.resolutionStep(),
            action.deliveryTiming(), action.consumptionTiming(), reset, OwnerLifePolicy.ALIVE_ONLY,
            action.pendingDeathPolicy(), targetRule, availability, targetSpec, null, TriggerInteraction.AUTOMATIC,
            PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, uses, effect, null, dysfunctionPolicy,
            ChoiceRequirement.REQUIRED);
    }

    public static void requiredNightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            TargetSpecResolver targetSpecResolver, AbilityAvailabilityRule availability, int uses,
            UseResetPolicy reset, ResolutionStep step, AbilityEffect effect) {
        ActionPolicy action = step == ResolutionStep.INFORMATION ? ActionPolicy.information() : ActionPolicy.deferred(step);
        requiredNightAction(id, targetRule, targetSpec, targetSpecResolver, availability, uses, reset, action, effect);
    }

    public static void requiredNightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            TargetSpecResolver targetSpecResolver, AbilityAvailabilityRule availability, int uses,
            UseResetPolicy reset, ActionPolicy action, AbilityEffect effect) {
        register(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, action.resolutionTiming(), action.resolutionStep(),
            action.deliveryTiming(), action.consumptionTiming(), reset, OwnerLifePolicy.ALIVE_ONLY,
            action.pendingDeathPolicy(), targetRule, availability, targetSpec, targetSpecResolver,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, uses, effect, null,
            DysfunctionPolicy.NO_EFFECT, ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.WAIT, action.targetValidationPolicy());
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ResolutionStep step,
            DysfunctionPolicy policy, AbilityEffect effect) {
        ActionPolicy action = step == ResolutionStep.INFORMATION ? ActionPolicy.information() : ActionPolicy.deferred(step);
        register(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, action.resolutionTiming(), action.resolutionStep(),
            action.deliveryTiming(), action.consumptionTiming(), reset, action.ownerLifePolicy(),
            action.pendingDeathPolicy(), targetRule, availability, targetSpec, null, TriggerInteraction.AUTOMATIC,
            PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, uses, effect, null, policy, ChoiceRequirement.OPTIONAL);
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionPolicy policy,
            AbilityEffect effect) {
        nightAction(id, targetRule, targetSpec, availability, uses, reset, policy, DysfunctionPolicy.NO_EFFECT, effect);
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionPolicy policy,
            DysfunctionPolicy dysfunctionPolicy, AbilityEffect effect) {
        nightAction(id, targetRule, targetSpec, availability, uses, reset, policy, dysfunctionPolicy, ActionVisibility.PRIVATE, effect);
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionPolicy policy,
            DysfunctionPolicy dysfunctionPolicy, ActionVisibility visibility, AbilityEffect effect) {
        register(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, policy.resolutionTiming(),
            policy.resolutionStep(), policy.deliveryTiming(), policy.consumptionTiming(), reset,
            policy.ownerLifePolicy(), policy.pendingDeathPolicy(), targetRule, availability, targetSpec,
            null, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, visibility,
            uses, effect, null, dysfunctionPolicy, ChoiceRequirement.OPTIONAL,
            PromptTimeoutPolicies.SKIP, policy.targetValidationPolicy());
    }

    public static void requiredNightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionPolicy policy,
            DysfunctionPolicy dysfunctionPolicy, AbilityEffect effect) {
        register(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, policy.resolutionTiming(),
            policy.resolutionStep(), policy.deliveryTiming(), policy.consumptionTiming(), reset,
            policy.ownerLifePolicy(), policy.pendingDeathPolicy(), targetRule, availability, targetSpec, null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, uses, effect,
            null, dysfunctionPolicy, ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.WAIT,
            policy.targetValidationPolicy());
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
            policy.ownerLifePolicy(), policy.pendingDeathPolicy(), targetRule, availability, targetSpec,
            targetSpecResolver, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            uses, effect, null, DysfunctionPolicy.NO_EFFECT, ChoiceRequirement.OPTIONAL,
            PromptTimeoutPolicies.SKIP, policy.targetValidationPolicy());
    }

    public static void dayAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            AbilityEffect effect) {
        dayAction(id, ActionWindow.FREE_DAY, targetRule, targetSpec, availability, uses, reset, visibility, effect);
    }

    public static void dayAction(String id, ActionWindow actionWindow, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            AbilityEffect effect) {
        if (!ActionWindowRules.isDaytime(actionWindow)) {
            throw new IllegalArgumentException("dayAction requires FREE_DAY or OPEN_DAY");
        }
        register(id, AbilityTrigger.ACTIVE_DAY, actionWindow, ResolutionStep.CONTROL,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, reset, OwnerLifePolicy.ALIVE_ONLY,
            targetRule, availability, targetSpec, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            visibility, uses, effect, null);
    }

    public static void dayAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            DysfunctionPolicy policy, AbilityEffect effect) {
        dayAction(id, ActionWindow.FREE_DAY, targetRule, targetSpec, availability, uses, reset, visibility, policy, effect);
    }

    public static void dayAction(String id, ActionWindow actionWindow, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            DysfunctionPolicy policy, AbilityEffect effect) {
        if (!ActionWindowRules.isDaytime(actionWindow)) {
            throw new IllegalArgumentException("dayAction requires FREE_DAY or OPEN_DAY");
        }
        register(id, AbilityTrigger.ACTIVE_DAY, actionWindow, ResolutionTiming.IMMEDIATE, ResolutionStep.CONTROL,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, reset, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, targetRule, availability, targetSpec, null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, visibility, uses, effect, null, policy);
    }

    public static void dayAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            ActionPolicy policy, DysfunctionPolicy dysfunction, AbilityEffect effect) {
        dayAction(id, ActionWindow.FREE_DAY, targetRule, targetSpec, availability, uses, reset, visibility,
            policy, dysfunction, effect);
    }

    public static void dayAction(String id, ActionWindow actionWindow, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            ActionPolicy policy, DysfunctionPolicy dysfunction, AbilityEffect effect) {
        if (!ActionWindowRules.isDaytime(actionWindow)) {
            throw new IllegalArgumentException("dayAction requires FREE_DAY or OPEN_DAY");
        }
        register(id, AbilityTrigger.ACTIVE_DAY, actionWindow, policy.resolutionTiming(),
            policy.resolutionStep(), policy.deliveryTiming(), policy.consumptionTiming(), reset,
            policy.ownerLifePolicy(), policy.pendingDeathPolicy(), targetRule, availability, targetSpec, null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, visibility, uses, effect, null, dysfunction,
            ChoiceRequirement.OPTIONAL, PromptTimeoutPolicies.SKIP, policy.targetValidationPolicy());
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, AbilityEffect effect) {
        eventTrigger(id, trigger, eventRule, targetRule, targetSpec, life, interaction,
            promptVisibility, ActionVisibility.PRIVATE, effect);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, ActionPolicy policy, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility actionVisibility, ChoiceRequirement choiceRequirement,
            PromptTimeoutPolicy timeoutPolicy, DysfunctionPolicy dysfunctionPolicy, AbilityEffect effect) {
        register(id, trigger, ActionWindow.NONE, policy.resolutionTiming(), policy.resolutionStep(),
            policy.deliveryTiming(), policy.consumptionTiming(), UseResetPolicy.NEVER, policy.ownerLifePolicy(),
            policy.pendingDeathPolicy(), targetRule, AbilityAvailability.ALWAYS, targetSpec, null, interaction,
            promptVisibility, actionVisibility, 1, effect, eventRule, dysfunctionPolicy, choiceRequirement,
            timeoutPolicy, policy.targetValidationPolicy());
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, DysfunctionPolicy policy, AbilityEffect effect) {
        register(id, trigger, ActionWindow.NONE, ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, life,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, targetRule, AbilityAvailability.ALWAYS, targetSpec, null,
            interaction, promptVisibility, ActionVisibility.PRIVATE, 1, effect, eventRule, policy);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility actionVisibility, AbilityEffect effect) {
        eventTrigger(id, trigger, eventRule, targetRule, targetSpec, life, interaction,
            promptVisibility, actionVisibility, ChoiceRequirement.OPTIONAL, DysfunctionPolicy.NO_EFFECT, effect);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, TargetSpecResolver targetSpecResolver,
            OwnerLifePolicy life, TriggerInteraction interaction, PromptVisibility promptVisibility,
            ActionVisibility actionVisibility, AbilityEffect effect) {
        register(id, trigger, ActionWindow.NONE, ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, life,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, targetRule, AbilityAvailability.ALWAYS,
            targetSpec, targetSpecResolver, interaction, promptVisibility, actionVisibility, 1,
            effect, eventRule, DysfunctionPolicy.NO_EFFECT);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility actionVisibility, ChoiceRequirement choiceRequirement,
            DysfunctionPolicy policy, AbilityEffect effect) {
        eventTrigger(id, trigger, eventRule, targetRule, targetSpec, life, interaction, promptVisibility,
            actionVisibility, choiceRequirement,
            defaultPromptTimeout(interaction, choiceRequirement),
            policy, effect);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility actionVisibility, ChoiceRequirement choiceRequirement,
            PromptTimeoutPolicy timeoutPolicy, DysfunctionPolicy policy, AbilityEffect effect) {
        eventTrigger(id, trigger, eventRule, targetRule, targetSpec, life, interaction, promptVisibility,
            actionVisibility, choiceRequirement, timeoutPolicy, TargetValidationPolicy.SELECTION_AND_RESOLUTION,
            policy, effect);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility actionVisibility, ChoiceRequirement choiceRequirement,
            PromptTimeoutPolicy timeoutPolicy, TargetValidationPolicy validationPolicy,
            DysfunctionPolicy policy, AbilityEffect effect) {
        eventTrigger(id, trigger, eventRule, targetRule, targetSpec, life, interaction, promptVisibility,
            actionVisibility, choiceRequirement, timeoutPolicy, validationPolicy, policy,
            net.methanium.veiled.game.ability.DeferredCheckpointPolicy.CASCADE, effect);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility actionVisibility, ChoiceRequirement choiceRequirement,
            PromptTimeoutPolicy timeoutPolicy, TargetValidationPolicy validationPolicy,
            DysfunctionPolicy policy, net.methanium.veiled.game.ability.DeferredCheckpointPolicy checkpoint, AbilityEffect effect) {
        AbilityRegistry.register(new AbilityDefinition(id, abilityNameTranslationKey(id),
            "ability.veiled." + id + ".description", trigger, ActionWindow.NONE, ResolutionTiming.IMMEDIATE,
            ResolutionStep.DEATH_EFFECTS, DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS,
            UseResetPolicy.NEVER, life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, validationPolicy,
            1, targetRule, effect, AbilityAvailability.ALWAYS, targetSpec, null, interaction,
            promptVisibility, actionVisibility, eventRule, choiceRequirement, timeoutPolicy, policy, checkpoint));
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            OwnerLifePolicy life, int uses, UseResetPolicy reset, AbilityEffect effect) {
        register(id, trigger, ActionWindow.NONE, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, reset, life, TargetRules.NONE, AbilityAvailability.ALWAYS,
            TargetSpec.none(), TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            uses, effect, eventRule);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            OwnerLifePolicy life, int uses, UseResetPolicy reset, DysfunctionPolicy dysfunctionPolicy,
            AbilityEffect effect) {
        register(id, trigger, ActionWindow.NONE, ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS,
            DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS, reset, life,
            PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetRules.NONE, AbilityAvailability.ALWAYS,
            TargetSpec.none(), null, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE,
            ActionVisibility.PRIVATE, uses, effect, eventRule, dysfunctionPolicy);
    }

    public static void register(String id, AbilityTrigger trigger, ActionWindow window, ResolutionStep step,
            DeliveryTiming delivery, ConsumptionTiming consumption, UseResetPolicy reset, OwnerLifePolicy life,
            TargetRule rule, AbilityAvailabilityRule availability, TargetSpec spec, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility visibility, int uses, AbilityEffect effect,
            EventRule eventRule) {
        register(id, trigger, window, ResolutionTiming.IMMEDIATE, step, delivery, consumption, reset,
            life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, rule, availability, spec, null,
            interaction, promptVisibility, visibility, uses, effect, eventRule, DysfunctionPolicy.NO_EFFECT);
    }

    private static void register(String id, AbilityTrigger trigger, ActionWindow window, ResolutionTiming timing,
            ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption, UseResetPolicy reset,
            OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath,
            TargetRule rule, AbilityAvailabilityRule availability, TargetSpec spec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction interaction, PromptVisibility promptVisibility, ActionVisibility visibility, int uses,
            AbilityEffect effect, EventRule eventRule, DysfunctionPolicy dysfunctionPolicy) {
        register(id, trigger, window, timing, step, delivery, consumption, reset, life, pendingDeath, rule,
            availability, spec, targetSpecResolver, interaction, promptVisibility, visibility, uses, effect,
            eventRule, dysfunctionPolicy, net.methanium.veiled.game.ability.ChoiceRequirement.OPTIONAL);
    }

    private static void register(String id, AbilityTrigger trigger, ActionWindow window, ResolutionTiming timing,
            ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption, UseResetPolicy reset,
            OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath, TargetRule rule,
            AbilityAvailabilityRule availability, TargetSpec spec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction interaction, PromptVisibility promptVisibility, ActionVisibility visibility, int uses,
            AbilityEffect effect, EventRule eventRule, DysfunctionPolicy dysfunctionPolicy,
            net.methanium.veiled.game.ability.ChoiceRequirement choiceRequirement) {
        register(id, trigger, window, timing, step, delivery, consumption, reset, life, pendingDeath, rule,
            availability, spec, targetSpecResolver, interaction, promptVisibility, visibility, uses, effect,
            eventRule, dysfunctionPolicy, choiceRequirement,
            defaultPromptTimeout(interaction, choiceRequirement));
    }

    private static void register(String id, AbilityTrigger trigger, ActionWindow window, ResolutionTiming timing,
            ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption, UseResetPolicy reset,
            OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath, TargetRule rule,
            AbilityAvailabilityRule availability, TargetSpec spec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction interaction, PromptVisibility promptVisibility, ActionVisibility visibility, int uses,
            AbilityEffect effect, EventRule eventRule, DysfunctionPolicy dysfunctionPolicy,
            net.methanium.veiled.game.ability.ChoiceRequirement choiceRequirement, PromptTimeoutPolicy timeoutPolicy) {
        register(id, trigger, window, timing, step, delivery, consumption, reset, life, pendingDeath, rule,
            availability, spec, targetSpecResolver, interaction, promptVisibility, visibility, uses, effect,
            eventRule, dysfunctionPolicy, choiceRequirement, timeoutPolicy,
            TargetValidationPolicy.SELECTION_AND_RESOLUTION);
    }

    private static void register(String id, AbilityTrigger trigger, ActionWindow window, ResolutionTiming timing,
            ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption, UseResetPolicy reset,
            OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath, TargetRule rule,
            AbilityAvailabilityRule availability, TargetSpec spec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction interaction, PromptVisibility promptVisibility, ActionVisibility visibility, int uses,
            AbilityEffect effect, EventRule eventRule, DysfunctionPolicy dysfunctionPolicy,
            ChoiceRequirement choiceRequirement, PromptTimeoutPolicy timeoutPolicy,
            TargetValidationPolicy targetValidation) {
        AbilityRegistry.register(new AbilityDefinition(id, abilityNameTranslationKey(id),
            "ability.veiled." + id + ".description", trigger, window, timing,
            step, delivery, consumption, reset, life, pendingDeath,
            targetValidation, uses, rule, effect, availability, spec,
            targetSpecResolver, interaction, promptVisibility, visibility, eventRule,
            choiceRequirement, timeoutPolicy, dysfunctionPolicy));
    }

    private static String abilityNameTranslationKey(String id) {
        return switch (id) {
            case "godfather_kill", "imp_kill" -> "ability.veiled.common.kill.name";
            case "shabaloth_kill", "greater_imp_kill" -> "ability.veiled.common.kill_two.name";
            default -> "ability.veiled." + id + ".name";
        };
    }

    private static PromptTimeoutPolicy defaultPromptTimeout(TriggerInteraction interaction,
            ChoiceRequirement requirement) {
        if (interaction == TriggerInteraction.PROMPTED && requirement == ChoiceRequirement.REQUIRED)
            throw new IllegalArgumentException("Required prompted abilities must specify an explicit PromptTimeoutPolicy");
        return PromptTimeoutPolicies.SKIP;
    }
}
