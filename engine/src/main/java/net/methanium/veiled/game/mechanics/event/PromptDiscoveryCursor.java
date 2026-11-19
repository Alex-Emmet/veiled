package net.methanium.veiled.game.mechanics.event;

import java.util.List;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;

public interface PromptDiscoveryCursor {
    boolean hasNext();
    void step();
    List<PendingAbilityPrompt> completedPrompts();
}
