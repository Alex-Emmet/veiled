package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.prompt.PromptTimeoutPolicies;
import net.methanium.veiled.game.prompt.PromptTimeoutPolicy;

public record AbilityDefinition(
    String id,
    String nameTranslationKey,
    String descriptionTranslationKey,

    AbilityTrigger trigger,
    ActionWindow actionWindow,

    ResolutionTiming resolutionTiming,
    ResolutionStep resolutionStep,
    DeliveryTiming deliveryTiming,

    ConsumptionTiming consumptionTiming,
    UseResetPolicy resetPolicy,

    OwnerLifePolicy ownerLifePolicy,
    PendingActionDeathPolicy pendingDeathPolicy,

    TargetValidationPolicy targetValidationPolicy,

    int maximumUses,

    TargetRule targetRule,
    AbilityEffect effect,
    AbilityAvailabilityRule availabilityRule,
    TargetSpec targetSpec,
    TargetSpecResolver targetSpecResolver,
    TriggerInteraction triggerInteraction,
    PromptVisibility promptVisibility,
    ActionVisibility actionVisibility,
    EventRule eventRule,
    ChoiceRequirement choiceRequirement,
    PromptTimeoutPolicy promptTimeoutPolicy,
    DysfunctionPolicy dysfunctionPolicy,
    DeferredCheckpointPolicy deferredCheckpointPolicy
) {
    public AbilityDefinition(
        String id,
        String nameTranslationKey,
        String descriptionTranslationKey,
        AbilityTrigger trigger,
        ActionWindow actionWindow,
        ResolutionTiming resolutionTiming,
        ResolutionStep resolutionStep,
        DeliveryTiming deliveryTiming,
        ConsumptionTiming consumptionTiming,
        UseResetPolicy resetPolicy,
        OwnerLifePolicy ownerLifePolicy,
        PendingActionDeathPolicy pendingDeathPolicy,
        int maximumUses,
        TargetRule targetRule,
        AbilityEffect effect
    ) {
        this(id, nameTranslationKey, descriptionTranslationKey, trigger, actionWindow,
            resolutionTiming, resolutionStep, deliveryTiming, consumptionTiming, resetPolicy,
            ownerLifePolicy, pendingDeathPolicy, TargetValidationPolicy.SELECTION_AND_RESOLUTION,
            maximumUses, targetRule, effect, AbilityAvailability.ALWAYS, TargetSpec.none(),
            null,
            TriggerInteraction.AUTOMATIC, PromptVisibility.PRIVATE, ActionVisibility.PRIVATE,
            EventRules.defaultFor(trigger), ChoiceRequirement.OPTIONAL, PromptTimeoutPolicies.SKIP, DysfunctionPolicy.NO_EFFECT);
    }

    public AbilityDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
            AbilityTrigger trigger, ActionWindow actionWindow, ResolutionTiming resolutionTiming,
            ResolutionStep resolutionStep, DeliveryTiming deliveryTiming, ConsumptionTiming consumptionTiming,
            UseResetPolicy resetPolicy, OwnerLifePolicy ownerLifePolicy,
            PendingActionDeathPolicy pendingDeathPolicy, TargetValidationPolicy targetValidationPolicy,
            int maximumUses, TargetRule targetRule, AbilityEffect effect, AbilityAvailabilityRule availabilityRule,
            TargetSpec targetSpec, TriggerInteraction triggerInteraction, PromptVisibility promptVisibility,
            ActionVisibility actionVisibility) {
        this(id, nameTranslationKey, descriptionTranslationKey, trigger, actionWindow, resolutionTiming,
            resolutionStep, deliveryTiming, consumptionTiming, resetPolicy, ownerLifePolicy, pendingDeathPolicy,
            targetValidationPolicy, maximumUses, targetRule, effect, availabilityRule, targetSpec,
            null,
            triggerInteraction, promptVisibility, actionVisibility, EventRules.defaultFor(trigger),
            ChoiceRequirement.OPTIONAL, PromptTimeoutPolicies.SKIP, DysfunctionPolicy.NO_EFFECT);
    }

    public AbilityDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
            AbilityTrigger trigger, ActionWindow actionWindow, ResolutionTiming resolutionTiming,
            ResolutionStep resolutionStep, DeliveryTiming deliveryTiming, ConsumptionTiming consumptionTiming,
            UseResetPolicy resetPolicy, OwnerLifePolicy ownerLifePolicy,
            PendingActionDeathPolicy pendingDeathPolicy, TargetValidationPolicy targetValidationPolicy,
            int maximumUses, TargetRule targetRule, AbilityEffect effect, AbilityAvailabilityRule availabilityRule,
            TargetSpec targetSpec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction triggerInteraction, PromptVisibility promptVisibility,
            ActionVisibility actionVisibility, EventRule eventRule) {
        this(id, nameTranslationKey, descriptionTranslationKey, trigger, actionWindow, resolutionTiming,
            resolutionStep, deliveryTiming, consumptionTiming, resetPolicy, ownerLifePolicy, pendingDeathPolicy,
            targetValidationPolicy, maximumUses, targetRule, effect, availabilityRule, targetSpec,
            targetSpecResolver, triggerInteraction, promptVisibility, actionVisibility, eventRule,
            ChoiceRequirement.OPTIONAL, PromptTimeoutPolicies.SKIP, DysfunctionPolicy.NO_EFFECT);
    }

    public AbilityDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
            AbilityTrigger trigger, ActionWindow actionWindow, ResolutionTiming resolutionTiming,
            ResolutionStep resolutionStep, DeliveryTiming deliveryTiming, ConsumptionTiming consumptionTiming,
            UseResetPolicy resetPolicy, OwnerLifePolicy ownerLifePolicy,
            PendingActionDeathPolicy pendingDeathPolicy, TargetValidationPolicy targetValidationPolicy,
            int maximumUses, TargetRule targetRule, AbilityEffect effect, AbilityAvailabilityRule availabilityRule,
            TargetSpec targetSpec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction triggerInteraction, PromptVisibility promptVisibility,
            ActionVisibility actionVisibility, EventRule eventRule,
            ChoiceRequirement choiceRequirement, DysfunctionPolicy dysfunctionPolicy) {
        this(id, nameTranslationKey, descriptionTranslationKey, trigger, actionWindow, resolutionTiming,
            resolutionStep, deliveryTiming, consumptionTiming, resetPolicy, ownerLifePolicy, pendingDeathPolicy,
            targetValidationPolicy, maximumUses, targetRule, effect, availabilityRule, targetSpec,
            targetSpecResolver, triggerInteraction, promptVisibility, actionVisibility, eventRule,
            choiceRequirement, defaultPromptTimeout(triggerInteraction, choiceRequirement), dysfunctionPolicy);
    }

    public AbilityDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
            AbilityTrigger trigger, ActionWindow actionWindow, ResolutionTiming resolutionTiming,
            ResolutionStep resolutionStep, DeliveryTiming deliveryTiming, ConsumptionTiming consumptionTiming,
            UseResetPolicy resetPolicy, OwnerLifePolicy ownerLifePolicy,
            PendingActionDeathPolicy pendingDeathPolicy, TargetValidationPolicy targetValidationPolicy,
            int maximumUses, TargetRule targetRule, AbilityEffect effect, AbilityAvailabilityRule availabilityRule,
            TargetSpec targetSpec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction triggerInteraction, PromptVisibility promptVisibility,
            ActionVisibility actionVisibility, EventRule eventRule,
            ChoiceRequirement choiceRequirement, PromptTimeoutPolicy promptTimeoutPolicy,
            DysfunctionPolicy dysfunctionPolicy) {
        this(id, nameTranslationKey, descriptionTranslationKey, trigger, actionWindow, resolutionTiming,
            resolutionStep, deliveryTiming, consumptionTiming, resetPolicy, ownerLifePolicy, pendingDeathPolicy,
            targetValidationPolicy, maximumUses, targetRule, effect, availabilityRule, targetSpec,
            targetSpecResolver, triggerInteraction, promptVisibility, actionVisibility, eventRule,
            choiceRequirement, promptTimeoutPolicy, dysfunctionPolicy, DeferredCheckpointPolicy.CASCADE);
    }

    public AbilityDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
            AbilityTrigger trigger, ActionWindow actionWindow, ResolutionTiming resolutionTiming,
            ResolutionStep resolutionStep, DeliveryTiming deliveryTiming, ConsumptionTiming consumptionTiming,
            UseResetPolicy resetPolicy, OwnerLifePolicy ownerLifePolicy,
            PendingActionDeathPolicy pendingDeathPolicy, TargetValidationPolicy targetValidationPolicy,
            int maximumUses, TargetRule targetRule, AbilityEffect effect, AbilityAvailabilityRule availabilityRule,
            TargetSpec targetSpec, TargetSpecResolver targetSpecResolver,
            TriggerInteraction triggerInteraction, PromptVisibility promptVisibility,
            ActionVisibility actionVisibility, EventRule eventRule,
            ChoiceRequirement choiceRequirement, PromptTimeoutPolicy promptTimeoutPolicy,
            DysfunctionPolicy dysfunctionPolicy, DeferredCheckpointPolicy deferredCheckpointPolicy) {
        this.id = id;
        this.nameTranslationKey = nameTranslationKey;
        this.descriptionTranslationKey = descriptionTranslationKey;
        this.trigger = trigger;
        this.actionWindow = actionWindow;
        this.resolutionTiming = resolutionTiming;
        this.resolutionStep = resolutionStep;
        this.deliveryTiming = deliveryTiming;
        this.consumptionTiming = consumptionTiming;
        this.resetPolicy = resetPolicy;
        this.ownerLifePolicy = ownerLifePolicy;
        this.pendingDeathPolicy = pendingDeathPolicy;
        this.targetValidationPolicy = targetValidationPolicy;
        this.maximumUses = maximumUses;
        this.targetRule = targetRule;
        this.effect = effect;
        this.availabilityRule = availabilityRule;
        this.targetSpec = targetSpec;
        this.targetSpecResolver = targetSpecResolver;
        this.triggerInteraction = triggerInteraction;
        this.promptVisibility = promptVisibility;
        this.actionVisibility = actionVisibility;
        this.eventRule = eventRule == null ? EventRules.defaultFor(trigger) : eventRule;
        this.choiceRequirement = choiceRequirement;
        this.promptTimeoutPolicy = promptTimeoutPolicy;
        this.dysfunctionPolicy = dysfunctionPolicy;
        this.deferredCheckpointPolicy = java.util.Objects.requireNonNull(deferredCheckpointPolicy);
    }

    private static PromptTimeoutPolicy defaultPromptTimeout(TriggerInteraction interaction,
            ChoiceRequirement requirement) {
        if (interaction != TriggerInteraction.AUTOMATIC && requirement == ChoiceRequirement.REQUIRED)
            throw new IllegalArgumentException("Required prompted abilities require an explicit timeout policy");
        return PromptTimeoutPolicies.SKIP;
    }

    public AbilityDefinition(String id, String nameTranslationKey, String descriptionTranslationKey,
            AbilityTrigger trigger, ActionWindow actionWindow, ResolutionTiming resolutionTiming,
            ResolutionStep resolutionStep, DeliveryTiming deliveryTiming, ConsumptionTiming consumptionTiming,
            UseResetPolicy resetPolicy, OwnerLifePolicy ownerLifePolicy,
            PendingActionDeathPolicy pendingDeathPolicy, TargetValidationPolicy targetValidationPolicy,
            int maximumUses, TargetRule targetRule, AbilityEffect effect, AbilityAvailabilityRule availabilityRule,
            TargetSpec targetSpec, TriggerInteraction triggerInteraction, PromptVisibility promptVisibility,
            ActionVisibility actionVisibility, EventRule eventRule) {
        this(id, nameTranslationKey, descriptionTranslationKey, trigger, actionWindow, resolutionTiming,
            resolutionStep, deliveryTiming, consumptionTiming, resetPolicy, ownerLifePolicy, pendingDeathPolicy,
            targetValidationPolicy, maximumUses, targetRule, effect, availabilityRule, targetSpec, null,
            triggerInteraction, promptVisibility, actionVisibility, eventRule);
    }

    public TargetSpec effectiveTargetSpec(TargetSpecContext context) {
        return targetSpecResolver == null ? targetSpec : targetSpecResolver.resolve(context);
    }
}
