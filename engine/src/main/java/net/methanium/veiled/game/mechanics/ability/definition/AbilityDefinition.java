package net.methanium.veiled.game.mechanics.ability.definition;

import java.util.Set;
import net.methanium.veiled.game.knowledge.presentation.RuleConcept;

import java.util.Objects;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityRule;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.event.EventRule;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.*;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecContext;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecResolver;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.mechanics.prompt.PromptTimeoutPolicy;

public record AbilityDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
        AbilityTrigger trigger, AbilityInputSpec input, AbilityLifecycleSpec lifecycle, AbilityEffect effect,
        AbilityAvailabilityRule availabilityRule, TriggerInteraction triggerInteraction,
        PromptVisibility promptVisibility, ActionVisibility actionVisibility, EventRule eventRule,
        DysfunctionPolicy dysfunctionPolicy, Set<RuleConcept> concepts) {
    public AbilityDefinition {
        concepts = Set.copyOf(concepts);
        Objects.requireNonNull(input);
        Objects.requireNonNull(lifecycle);
        eventRule = eventRule == null ? EventRules.defaultFor(trigger) : eventRule;
    }

    public AbilityDefinition(String id, String name, String description, AbilityTrigger trigger,
            AbilityInputSpec input, AbilityLifecycleSpec lifecycle, AbilityEffect effect, AbilityAvailabilityRule availability,
            TriggerInteraction interaction, PromptVisibility promptVisibility, ActionVisibility visibility,
            EventRule eventRule, DysfunctionPolicy dysfunction) {
        this(id, name, description, trigger, input, lifecycle, effect, availability, interaction,
            promptVisibility, visibility, eventRule, dysfunction, Set.of());
    }

    public AbilityDefinition withConcepts(Set<RuleConcept> values) {
        return new AbilityDefinition(id, nameTranslationKey, descriptionTranslationKey, trigger, input, lifecycle, effect,
            availabilityRule, triggerInteraction, promptVisibility, actionVisibility, eventRule, dysfunctionPolicy, values);
    }

    public AbilityDefinition(String id, String name, String description, AbilityTrigger trigger, ActionWindow window,
            ResolutionTiming timing, ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption,
            UseResetPolicy reset, OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath, int maximumUses,
            TargetRule targetRule, AbilityEffect effect) {
        this(id, name, description, trigger, window, timing, step, delivery, consumption, reset, life, pendingDeath,
            TargetValidationPolicy.SELECTION_AND_RESOLUTION, maximumUses, targetRule, effect, AbilityAvailability.ALWAYS,
            TargetSpec.none(), null, TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            EventRules.defaultFor(trigger), ChoiceRequirement.OPTIONAL, PromptTimeoutPolicies.SKIP, DysfunctionPolicy.NO_EFFECT);
    }

    public AbilityDefinition(String id, String name, String description, AbilityTrigger trigger, ActionWindow window,
            ResolutionTiming timing, ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption,
            UseResetPolicy reset, OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath,
            TargetValidationPolicy validation, int maximumUses, TargetRule targetRule, AbilityEffect effect,
            AbilityAvailabilityRule availability, TargetSpec targetSpec, TriggerInteraction interaction,
            PromptVisibility promptVisibility, ActionVisibility visibility) {
        this(id, name, description, trigger, window, timing, step, delivery, consumption, reset, life, pendingDeath,
            validation, maximumUses, targetRule, effect, availability, targetSpec, null, interaction, promptVisibility,
            visibility, EventRules.defaultFor(trigger), ChoiceRequirement.OPTIONAL, PromptTimeoutPolicies.SKIP, DysfunctionPolicy.NO_EFFECT);
    }

    public AbilityDefinition(String id, String name, String description, AbilityTrigger trigger, ActionWindow window,
            ResolutionTiming timing, ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption,
            UseResetPolicy reset, OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath,
            TargetValidationPolicy validation, int maximumUses, TargetRule targetRule, AbilityEffect effect,
            AbilityAvailabilityRule availability, TargetSpec targetSpec, TargetSpecResolver targets,
            TriggerInteraction interaction, PromptVisibility promptVisibility, ActionVisibility visibility,
            EventRule eventRule, ChoiceRequirement choice, PromptTimeoutPolicy timeout, DysfunctionPolicy dysfunction) {
        this(id, name, description, trigger, window, timing, step, delivery, consumption, reset, life, pendingDeath,
            validation, maximumUses, targetRule, effect, availability, targetSpec, targets, interaction, promptVisibility,
            visibility, eventRule, choice, timeout, dysfunction, DeferredCheckpointPolicy.CASCADE,
            choice == ChoiceRequirement.OPTIONAL && !id.equals("po_kill")
                ? AutomaticPassPolicy.AFTER_400_TICKS : AutomaticPassPolicy.DISABLED);
    }

    public AbilityDefinition(String id, String name, String description, AbilityTrigger trigger, ActionWindow window,
            ResolutionTiming timing, ResolutionStep step, DeliveryTiming delivery, ConsumptionTiming consumption,
            UseResetPolicy reset, OwnerLifePolicy life, PendingActionDeathPolicy pendingDeath,
            TargetValidationPolicy validation, int maximumUses, TargetRule targetRule, AbilityEffect effect,
            AbilityAvailabilityRule availability, TargetSpec targetSpec, TargetSpecResolver targets,
            TriggerInteraction interaction, PromptVisibility promptVisibility, ActionVisibility visibility,
            EventRule eventRule, ChoiceRequirement choice, PromptTimeoutPolicy timeout, DysfunctionPolicy dysfunction,
            DeferredCheckpointPolicy checkpoint, AutomaticPassPolicy automaticPass) {
        this(id, name, description, trigger,
            new AbilityInputSpec(window, targetRule, targetSpec, targets, choice, timeout, automaticPass),
            new AbilityLifecycleSpec(timing, step, delivery, consumption, reset, maximumUses, life, pendingDeath,
                validation, checkpoint), effect, availability, interaction, promptVisibility, visibility, eventRule, dysfunction);
    }

    public static AbilityDefinitionBuilder builder(String id) { return new AbilityDefinitionBuilder(id); }
    public ActionWindow actionWindow() { return input.actionWindow(); }
    public TargetRule targetRule() { return input.targetRule(); }
    public TargetSpec targetSpec() { return input.targetSpec(); }
    public TargetSpecResolver targetSpecResolver() { return input.targetSpecResolver(); }
    public ChoiceRequirement choiceRequirement() { return input.choiceRequirement(); }
    public PromptTimeoutPolicy promptTimeoutPolicy() { return input.promptTimeoutPolicy(); }
    public AutomaticPassPolicy automaticPassPolicy() { return input.automaticPassPolicy(); }
    public ResolutionTiming resolutionTiming() { return lifecycle.resolutionTiming(); }
    public ResolutionStep resolutionStep() { return lifecycle.resolutionStep(); }
    public DeliveryTiming deliveryTiming() { return lifecycle.deliveryTiming(); }
    public ConsumptionTiming consumptionTiming() { return lifecycle.consumptionTiming(); }
    public UseResetPolicy resetPolicy() { return lifecycle.resetPolicy(); }
    public int maximumUses() { return lifecycle.maximumUses(); }
    public OwnerLifePolicy ownerLifePolicy() { return lifecycle.ownerLifePolicy(); }
    public PendingActionDeathPolicy pendingDeathPolicy() { return lifecycle.pendingDeathPolicy(); }
    public TargetValidationPolicy targetValidationPolicy() { return lifecycle.targetValidationPolicy(); }
    public DeferredCheckpointPolicy deferredCheckpointPolicy() { return lifecycle.deferredCheckpointPolicy(); }

    public TargetSpec effectiveTargetSpec(TargetSpecContext context) {
        return input.targetSpecResolver() == null ? input.targetSpec() : input.targetSpecResolver().resolve(context);
    }
}
