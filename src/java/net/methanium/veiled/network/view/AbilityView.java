package net.methanium.veiled.network.view;

import java.util.UUID;

import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.action.NightDecisionState;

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
    int autoPassSecondsRemaining
) {
    public AbilityView(UUID instanceId, String id, String name, String description, String presentationId,
            int usesRemaining, TargetSpec targetSpec, AbilityTargetData selectedTarget,
            ChoiceRequirement choiceRequirement, NightDecisionState nightDecisionState,
            boolean selectionLocked, boolean manual, boolean availableNow) {
        this(instanceId, id, name, description, presentationId, usesRemaining, targetSpec, selectedTarget,
            choiceRequirement, nightDecisionState, selectionLocked, manual, availableNow, 0);
    }
}
