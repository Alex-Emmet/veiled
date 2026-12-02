package net.methanium.veiled.game.mechanics.prompt;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.event.GameEvent;

public record PendingAbilityPrompt(UUID promptId, UUID player, UUID abilityInstance,
        GameEvent trigger, TargetSpec targetSpec, PromptVisibility visibility, long timeoutTick,
        int ownerRoleGeneration, PromptRoute route) {
    public PendingAbilityPrompt withTimeoutTick(long deadline) {
        if (timeoutTick == deadline) return this;
        return new PendingAbilityPrompt(promptId, player, abilityInstance, trigger,
            targetSpec, visibility, deadline, ownerRoleGeneration, route);
    }

    public PendingAbilityPrompt(UUID promptId, UUID player, UUID abilityInstance, GameEvent trigger,
            TargetSpec targetSpec, PromptVisibility visibility, long timeoutTick) {
        this(promptId, player, abilityInstance, trigger, targetSpec, visibility, timeoutTick, 0, PromptRoute.TRIGGER_NOW);
    }
}
