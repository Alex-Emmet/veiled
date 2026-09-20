package net.methanium.veiled.game.prompt;

import java.util.UUID;

import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.event.GameEvent;

public record PendingAbilityPrompt(UUID promptId, UUID player, UUID abilityInstance,
        GameEvent trigger, TargetSpec targetSpec, PromptVisibility visibility, long deadlineTick) {}
