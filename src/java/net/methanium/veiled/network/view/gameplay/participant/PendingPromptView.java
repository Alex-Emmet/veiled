package net.methanium.veiled.network.view.gameplay.participant;

import java.util.Set;
import net.methanium.veiled.game.knowledge.presentation.RuleConcept;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

public record PendingPromptView(
    UUID promptId,
    UUID ownerId,
    String abilityId,
    String abilityName,
    String abilityDescription,
    String presentationId,
    TargetSpec targetSpec,
    PromptVisibility visibility,
    ChoiceRequirement choiceRequirement,
    long timeoutTick,
    boolean canAnswer,
    Set<RuleConcept> concepts,
    ChoiceProgressView progress
) {
    public PendingPromptView { concepts = Set.copyOf(concepts); }

    public PendingPromptView(UUID promptId, UUID ownerId, String abilityId, String abilityName, String abilityDescription,
            String presentationId, TargetSpec targetSpec, PromptVisibility visibility, ChoiceRequirement choiceRequirement,
            long timeoutTick, boolean canAnswer, Set<RuleConcept> concepts) {
        this(promptId, ownerId, abilityId, abilityName, abilityDescription, presentationId, targetSpec, visibility,
            choiceRequirement, timeoutTick, canAnswer, concepts, null);
    }

    public PendingPromptView(UUID promptId, UUID ownerId, String abilityId, String abilityName, String abilityDescription,
            String presentationId, TargetSpec targetSpec, PromptVisibility visibility, ChoiceRequirement choiceRequirement,
            long timeoutTick, boolean canAnswer) {
        this(promptId, ownerId, abilityId, abilityName, abilityDescription, presentationId, targetSpec, visibility,
            choiceRequirement, timeoutTick, canAnswer, Set.of());
    }
}
