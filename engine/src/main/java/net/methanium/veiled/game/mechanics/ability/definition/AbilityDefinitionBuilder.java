package net.methanium.veiled.game.mechanics.ability.definition;

import java.util.Set;
import net.methanium.veiled.game.knowledge.presentation.RuleConcept;

import java.util.Objects;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityRule;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.event.EventRule;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;

public final class AbilityDefinitionBuilder {
    private final String id;
    private String name;
    private String description;
    private AbilityTrigger trigger;
    private EventRule eventRule;
    private AbilityInputSpec input;
    private AbilityLifecycleSpec lifecycle;
    private TriggerInteraction interaction = TriggerInteraction.AUTOMATIC;
    private PromptVisibility promptVisibility = PromptVisibility.PRIVATE;
    private ActionVisibility visibility = ActionVisibility.PRIVATE;
    private DysfunctionPolicy dysfunction = DysfunctionPolicy.NO_EFFECT;
    private AbilityAvailabilityRule availability = AbilityAvailability.ALWAYS;
    private AbilityEffect effect;
    private Set<RuleConcept> concepts = Set.of();

    AbilityDefinitionBuilder(String id) { this.id = Objects.requireNonNull(id); }
    public AbilityDefinitionBuilder text(String name, String description) { this.name = name; this.description = description; return this; }
    public AbilityDefinitionBuilder trigger(AbilityTrigger trigger, EventRule eventRule) { this.trigger = trigger; this.eventRule = eventRule; return this; }
    public AbilityDefinitionBuilder input(AbilityInputSpec input) { this.input = input; return this; }
    public AbilityDefinitionBuilder lifecycle(AbilityLifecycleSpec lifecycle) { this.lifecycle = lifecycle; return this; }
    public AbilityDefinitionBuilder interaction(TriggerInteraction interaction, PromptVisibility visibility) { this.interaction = interaction; this.promptVisibility = visibility; return this; }
    public AbilityDefinitionBuilder visibility(ActionVisibility visibility) { this.visibility = visibility; return this; }
    public AbilityDefinitionBuilder dysfunction(DysfunctionPolicy dysfunction) { this.dysfunction = dysfunction; return this; }
    public AbilityDefinitionBuilder availability(AbilityAvailabilityRule availability) { this.availability = availability; return this; }
    public AbilityDefinitionBuilder effect(AbilityEffect effect) { this.effect = effect; return this; }

    public AbilityDefinitionBuilder concepts(RuleConcept... concepts) {
        this.concepts = Set.of(concepts);
        return this;
    }

    public AbilityDefinition build() {
        var i = Objects.requireNonNull(input);
        var l = Objects.requireNonNull(lifecycle);
        var definition = new AbilityDefinition(id, name, description, trigger, i, l, effect, availability,
            interaction, promptVisibility, visibility, eventRule, dysfunction, concepts);
        AbilityDefinitionValidator.validate(definition);
        return definition;
    }
}
