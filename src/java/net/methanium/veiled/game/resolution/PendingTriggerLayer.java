package net.methanium.veiled.game.resolution;

import java.util.List;

import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;

public record PendingTriggerLayer(List<AbilityResolution> automatic, List<PendingAbilityPrompt> prompts) {
    public PendingTriggerLayer {
        automatic = List.copyOf(automatic);
        prompts = List.copyOf(prompts);
    }
}
