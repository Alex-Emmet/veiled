package net.methanium.veiled.game.prompt;

import java.util.UUID;

import net.methanium.veiled.game.ability.PromptVisibility;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.event.GameEvent;

public record PendingAbilityPrompt(UUID promptId, UUID player, UUID abilityInstance,
        GameEvent trigger, TargetSpec targetSpec, PromptVisibility visibility, long timeoutTick,
        int ownerRoleGeneration, PromptRoute route) {
    public PendingAbilityPrompt(UUID promptId, UUID player, UUID abilityInstance, GameEvent trigger,
            TargetSpec targetSpec, PromptVisibility visibility, long timeoutTick) {
        this(promptId, player, abilityInstance, trigger, targetSpec, visibility, timeoutTick, 0, PromptRoute.TRIGGER_NOW);
    }
}
