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

import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;

public record AbilityView(
    UUID instanceId,
    String id,
    String name,
    String description,
    String presentationId,
    int usesRemaining,
    TargetSpec targetSpec,
    AbilityTargetData selectedTarget,
    ChoiceRequirement choiceRequirement,
    NightDecisionState nightDecisionState,
    boolean selectionLocked,
    boolean manual,
    boolean availableNow,
    int autoPassSecondsRemaining,
    Set<RuleConcept> concepts
) {
    public AbilityView { concepts = Set.copyOf(concepts); }

    public AbilityView(UUID instanceId, String id, String name, String description, String presentationId,
            int usesRemaining, TargetSpec targetSpec, AbilityTargetData selectedTarget,
            ChoiceRequirement choiceRequirement, NightDecisionState nightDecisionState,
            boolean selectionLocked, boolean manual, boolean availableNow, int autoPassSecondsRemaining) {
        this(instanceId, id, name, description, presentationId, usesRemaining, targetSpec, selectedTarget,
            choiceRequirement, nightDecisionState, selectionLocked, manual, availableNow, autoPassSecondsRemaining, Set.of());
    }

    public AbilityView(UUID instanceId, String id, String name, String description, String presentationId,
            int usesRemaining, TargetSpec targetSpec, AbilityTargetData selectedTarget,
            ChoiceRequirement choiceRequirement, NightDecisionState nightDecisionState,
            boolean selectionLocked, boolean manual, boolean availableNow) {
        this(instanceId, id, name, description, presentationId, usesRemaining, targetSpec, selectedTarget,
            choiceRequirement, nightDecisionState, selectionLocked, manual, availableNow, 0);
    }
}
