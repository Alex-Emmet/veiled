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
    boolean menuBinding,
    boolean hotbarBinding,
    int usesRemaining,
    TargetSpec targetSpec,
    AbilityTargetData selectedTarget,
    ChoiceRequirement choiceRequirement,
    NightDecisionState nightDecisionState,
    boolean selectionLocked,
    boolean manual,
    boolean availableNow
) {}
