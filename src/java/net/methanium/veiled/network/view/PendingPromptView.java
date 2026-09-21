package net.methanium.veiled.network.view;

import java.util.UUID;

import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.TargetSpec;

public record PendingPromptView(
    UUID promptId,
    UUID ownerId,
    UUID abilityInstance,
    String abilityId,
    TargetSpec targetSpec,
    PromptVisibility visibility,
    long deadlineTick,
    boolean canAnswer
) {}
