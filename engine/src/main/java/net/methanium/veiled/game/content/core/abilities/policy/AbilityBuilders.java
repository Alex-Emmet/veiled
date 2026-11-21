package net.methanium.veiled.game.content.core.abilities.policy;

import net.methanium.veiled.game.knowledge.presentation.RuleConcept;
import net.methanium.veiled.game.content.core.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityRule;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInputSpec;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindowRules;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.event.EventRule;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecResolver;
import net.methanium.veiled.game.mechanics.ability.policy.TargetValidationPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicy;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;

public final class AbilityBuilders {
    private AbilityBuilders() {}

    public static void standardNightLethal(String id) {
        requiredNightAction(id, TargetRules.LIVING_PLAYER, TargetSpec.player(true, true),
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                effects.lethal(new net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt(intent.actorId(),
                    ((net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    id, net.methanium.veiled.game.mechanics.death.model.AttackKind.DEMON_NIGHT_KILL, net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy.NORMAL));
                return true;
            });
    }

    public static void startInfo(String id, AbilityEffect effect) {
        startInfo(id, DysfunctionPolicy.NO_EFFECT, effect);
    }

    public static void startInfo(String id, DysfunctionPolicy policy, AbilityEffect effect) {
        registerPolicy(id, AbilityTrigger.START_OF_GAME, ActionWindow.NONE, new ActionPolicy(ResolutionTiming.IMMEDIATE, ResolutionStep.INFORMATION, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            UseResetPolicy.NEVER, 1, ChoiceRequirement.OPTIONAL, defaultPromptTimeout(TriggerInteraction.AUTOMATIC, ChoiceRequirement.OPTIONAL), policy,
            TargetRules.NONE, AbilityAvailability.ALWAYS, TargetSpec.none(), null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, null);
    }

    public static void nightlyInfo(String id, AbilityAvailabilityRule availability, DysfunctionPolicy policy, AbilityEffect effect) {
        nightlyInfo(id, availability, policy, effect, DeliveryTiming.NEXT_MORNING);
    }

    public static void nightlyImmediateInfo(String id, AbilityAvailabilityRule availability, DysfunctionPolicy policy, AbilityEffect effect) {
        nightlyInfo(id, availability, policy, effect, DeliveryTiming.IMMEDIATE);
    }

    private static void nightlyInfo(String id, AbilityAvailabilityRule availability, DysfunctionPolicy policy,
            AbilityEffect effect, DeliveryTiming delivery) {
        registerPolicy(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, new ActionPolicy(ResolutionTiming.IMMEDIATE, ResolutionStep.INFORMATION, delivery,
            ConsumptionTiming.ON_SUCCESS, OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            UseResetPolicy.EACH_NIGHT, 1, ChoiceRequirement.OPTIONAL, defaultPromptTimeout(TriggerInteraction.AUTOMATIC, ChoiceRequirement.OPTIONAL), policy,
            TargetRules.NONE, availability, TargetSpec.none(), null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, null);
    }

    public static void nightlyEvent(String id, EventRule eventRule, ResolutionStep step,
            OwnerLifePolicy life, AbilityEffect effect) {
        nightlyEvent(id, eventRule, step, life, AbilityAvailability.ALWAYS, effect);
    }

    public static void nightlyEvent(String id, EventRule eventRule, ResolutionStep step,
            OwnerLifePolicy life, AbilityAvailabilityRule availability, AbilityEffect effect) {
        registerPolicy(id, AbilityTrigger.EACH_NIGHT, ActionWindow.NONE, new ActionPolicy(ResolutionTiming.IMMEDIATE, step, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            UseResetPolicy.EACH_NIGHT, 1, ChoiceRequirement.OPTIONAL, defaultPromptTimeout(TriggerInteraction.AUTOMATIC, ChoiceRequirement.OPTIONAL), DysfunctionPolicy.NO_EFFECT,
            TargetRules.NONE, availability, TargetSpec.none(), null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, eventRule);
    }

    public static void requiredNightAction(String id, AbilityInputSpec input, AbilityAvailabilityRule availability, int uses,
            UseResetPolicy reset, ActionPolicy action, AbilityEffect effect) {
        registerPolicy(id, AbilityTrigger.ACTIVE_NIGHT, action, reset, uses, DysfunctionPolicy.NO_EFFECT, input, availability,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, null);
    }

    public static void nightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ResolutionStep step,
            AbilityEffect effect) {
        nightAction(id, targetRule, targetSpec, availability, uses, reset,
            step == ResolutionStep.INFORMATION ? ActionPolicy.information() : ActionPolicy.deferred(step), effect);
    }

    public static void requiredNightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ResolutionStep step,
            AbilityEffect effect, RuleConcept... concepts) {
        requiredNightAction(id, targetRule, targetSpec, availability, uses, reset, step,
            DysfunctionPolicy.NO_EFFECT, effect, concepts);
    }

    public static void requiredNightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ResolutionStep step,
            DysfunctionPolicy dysfunctionPolicy, AbilityEffect effect, RuleConcept... concepts) {
        ActionPolicy action = step == ResolutionStep.INFORMATION ? ActionPolicy.information() : ActionPolicy.deferred(step);
        registerPolicy(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, new ActionPolicy(action.resolutionTiming(), action.resolutionStep(), action.deliveryTiming(),
            action.consumptionTiming(), OwnerLifePolicy.ALIVE_ONLY, action.pendingDeathPolicy(), TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            reset, uses, ChoiceRequirement.REQUIRED, defaultPromptTimeout(TriggerInteraction.AUTOMATIC, ChoiceRequirement.REQUIRED), dysfunctionPolicy,
            targetRule, availability, targetSpec, null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, null, concepts);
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
        registerPolicy(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, action,
            reset, uses, ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.WAIT, DysfunctionPolicy.NO_EFFECT,
            targetRule, availability, targetSpec, targetSpecResolver,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, null);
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
        registerPolicy(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, policy,
            reset, uses, ChoiceRequirement.OPTIONAL, PromptTimeoutPolicies.SKIP, dysfunctionPolicy,
            targetRule, availability, targetSpec, null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, visibility, effect, null);
    }

    public static void requiredNightAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionPolicy policy,
            DysfunctionPolicy dysfunctionPolicy, AbilityEffect effect) {
        registerPolicy(id, AbilityTrigger.ACTIVE_NIGHT, ActionWindow.NIGHT, policy,
            reset, uses, ChoiceRequirement.REQUIRED, PromptTimeoutPolicies.WAIT, dysfunctionPolicy,
            targetRule, availability, targetSpec, null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, null);
    }

    public static void dayAction(String id, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            AbilityEffect effect) {
        dayAction(id, ActionWindow.FREE_DAY, targetRule, targetSpec, availability, uses, reset, visibility, effect);
    }

    public static void dayAction(String id, ActionWindow actionWindow, TargetRule targetRule, TargetSpec targetSpec,
            AbilityAvailabilityRule availability, int uses, UseResetPolicy reset, ActionVisibility visibility,
            AbilityEffect effect) {
        dayAction(id, actionWindow, targetRule, targetSpec, availability, uses, reset, visibility, DysfunctionPolicy.NO_EFFECT, effect);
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
        registerPolicy(id, AbilityTrigger.ACTIVE_DAY, actionWindow, new ActionPolicy(ResolutionTiming.IMMEDIATE, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, OwnerLifePolicy.ALIVE_ONLY, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            reset, uses, ChoiceRequirement.OPTIONAL, defaultPromptTimeout(TriggerInteraction.AUTOMATIC, ChoiceRequirement.OPTIONAL), policy,
            targetRule, availability, targetSpec, null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, visibility, effect, null);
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
        registerPolicy(id, trigger, ActionWindow.NONE, policy,
            UseResetPolicy.NEVER, 1, choiceRequirement, timeoutPolicy, dysfunctionPolicy,
            targetRule, AbilityAvailability.ALWAYS, targetSpec, null,
            interaction, promptVisibility, actionVisibility, effect, eventRule);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, DysfunctionPolicy policy, AbilityEffect effect) {
        registerPolicy(id, trigger, ActionWindow.NONE, new ActionPolicy(ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            UseResetPolicy.NEVER, 1, ChoiceRequirement.OPTIONAL, defaultPromptTimeout(interaction, ChoiceRequirement.OPTIONAL), policy,
            targetRule, AbilityAvailability.ALWAYS, targetSpec, null,
            interaction, promptVisibility, ActionVisibility.PRIVATE, effect, eventRule);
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
        registerPolicy(id, trigger, ActionWindow.NONE, new ActionPolicy(ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            UseResetPolicy.NEVER, 1, ChoiceRequirement.OPTIONAL, defaultPromptTimeout(interaction, ChoiceRequirement.OPTIONAL), DysfunctionPolicy.NO_EFFECT,
            targetRule, AbilityAvailability.ALWAYS, targetSpec, targetSpecResolver,
            interaction, promptVisibility, actionVisibility, effect, eventRule);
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
            net.methanium.veiled.game.mechanics.ability.policy.DeferredCheckpointPolicy.CASCADE, effect);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            TargetRule targetRule, TargetSpec targetSpec, OwnerLifePolicy life, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility actionVisibility, ChoiceRequirement choiceRequirement,
            PromptTimeoutPolicy timeoutPolicy, TargetValidationPolicy validationPolicy,
            DysfunctionPolicy policy, net.methanium.veiled.game.mechanics.ability.policy.DeferredCheckpointPolicy checkpoint, AbilityEffect effect) {
        AbilityRegistry.register(new AbilityDefinition(id, abilityNameTranslationKey(id),
            "ability.veiled." + id + ".description", trigger, ActionWindow.NONE, ResolutionTiming.IMMEDIATE,
            ResolutionStep.DEATH_EFFECTS, DeliveryTiming.IMMEDIATE, ConsumptionTiming.ON_SUCCESS,
            UseResetPolicy.NEVER, life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, validationPolicy,
            1, targetRule, effect, AbilityAvailability.ALWAYS, targetSpec, null, interaction,
            promptVisibility, actionVisibility, eventRule, choiceRequirement, timeoutPolicy, policy, checkpoint,
            choiceRequirement == ChoiceRequirement.OPTIONAL
                ? net.methanium.veiled.game.mechanics.ability.definition.AutomaticPassPolicy.AFTER_400_TICKS
                : net.methanium.veiled.game.mechanics.ability.definition.AutomaticPassPolicy.DISABLED));
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            OwnerLifePolicy life, int uses, UseResetPolicy reset, AbilityEffect effect) {
        registerPolicy(id, trigger, ActionWindow.NONE, new ActionPolicy(ResolutionTiming.IMMEDIATE, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            reset, uses, ChoiceRequirement.OPTIONAL, defaultPromptTimeout(TriggerInteraction.AUTOMATIC, ChoiceRequirement.OPTIONAL), DysfunctionPolicy.NO_EFFECT,
            TargetRules.NONE, AbilityAvailability.ALWAYS, TargetSpec.none(), null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, eventRule);
    }

    public static void eventTrigger(String id, AbilityTrigger trigger, EventRule eventRule,
            OwnerLifePolicy life, int uses, UseResetPolicy reset, DysfunctionPolicy dysfunctionPolicy,
            AbilityEffect effect) {
        registerPolicy(id, trigger, ActionWindow.NONE, new ActionPolicy(ResolutionTiming.IMMEDIATE, ResolutionStep.DEATH_EFFECTS, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, life, PendingActionDeathPolicy.RESOLVE_AFTER_DEATH, TargetValidationPolicy.SELECTION_AND_RESOLUTION),
            reset, uses, ChoiceRequirement.OPTIONAL, defaultPromptTimeout(TriggerInteraction.AUTOMATIC, ChoiceRequirement.OPTIONAL), dysfunctionPolicy,
            TargetRules.NONE, AbilityAvailability.ALWAYS, TargetSpec.none(), null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, effect, eventRule);
    }

    private static void registerPolicy(String id, AbilityTrigger trigger, ActionWindow window, ActionPolicy action,
            UseResetPolicy reset, int uses, ChoiceRequirement choiceRequirement, PromptTimeoutPolicy timeoutPolicy,
            DysfunctionPolicy dysfunctionPolicy, TargetRule rule, AbilityAvailabilityRule availability,
            TargetSpec spec, TargetSpecResolver targetSpecResolver, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility visibility, AbilityEffect effect, EventRule eventRule, RuleConcept... concepts) {
        var input = new AbilityInputSpec(window, rule, spec,
            targetSpecResolver, choiceRequirement, timeoutPolicy,
            choiceRequirement == ChoiceRequirement.OPTIONAL
                ? net.methanium.veiled.game.mechanics.ability.definition.AutomaticPassPolicy.AFTER_400_TICKS
                : net.methanium.veiled.game.mechanics.ability.definition.AutomaticPassPolicy.DISABLED);
        registerPolicy(id, trigger, action, reset, uses, dysfunctionPolicy, input, availability,
            interaction, promptVisibility, visibility, effect, eventRule, concepts);
    }

    private static void registerPolicy(String id, AbilityTrigger trigger, ActionPolicy action,
            UseResetPolicy reset, int uses, DysfunctionPolicy dysfunctionPolicy, AbilityInputSpec input,
            AbilityAvailabilityRule availability, TriggerInteraction interaction, PromptVisibility promptVisibility,
            ActionVisibility visibility, AbilityEffect effect, EventRule eventRule, RuleConcept... concepts) {
        var lifecycle = new net.methanium.veiled.game.mechanics.ability.definition.AbilityLifecycleSpec(
            action.resolutionTiming(), action.resolutionStep(), action.deliveryTiming(), action.consumptionTiming(),
            reset, uses, action.ownerLifePolicy(), action.pendingDeathPolicy(), action.targetValidationPolicy(),
            net.methanium.veiled.game.mechanics.ability.policy.DeferredCheckpointPolicy.CASCADE);
        AbilityRegistry.register(AbilityDefinition.builder(id)
            .text(abilityNameTranslationKey(id), "ability.veiled." + id + ".description")
            .trigger(trigger, eventRule).input(input).lifecycle(lifecycle).interaction(interaction, promptVisibility)
            .visibility(visibility).dysfunction(dysfunctionPolicy).availability(availability).effect(effect).concepts(concepts).build());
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
