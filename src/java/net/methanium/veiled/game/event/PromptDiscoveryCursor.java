package net.methanium.veiled.game.event;

import java.util.List;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;

public interface PromptDiscoveryCursor {
    boolean hasNext();
    void step();
    List<PendingAbilityPrompt> completedPrompts();
}
