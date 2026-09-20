package net.methanium.veiled.game.event;

import java.util.List;

import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;

public record TriggerDispatch(List<AbilityResolution> automatic, List<PendingAbilityPrompt> prompts) {
    public TriggerDispatch {
        automatic = List.copyOf(automatic);
        prompts = List.copyOf(prompts);
    }
}
