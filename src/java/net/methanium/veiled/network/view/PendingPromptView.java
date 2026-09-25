package net.methanium.veiled.network.view;

import java.util.UUID;

import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.ChoiceRequirement;
import net.methanium.veiled.game.ability.TargetSpec;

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
    long deadlineTick,
    boolean canAnswer
) {}
