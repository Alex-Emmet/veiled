package net.methanium.veiled.game.mechanics.resolution;

import java.util.Collection;
import net.methanium.veiled.game.mechanics.choice.CascadeId;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.session.state.GameSession;

final class ResolutionInputOpening {
    private ResolutionInputOpening() {}

    static boolean open(GameSession session, CascadeId cascade, long tick,
            Collection<PendingAbilityPrompt> ordinary) {
        session.prompts().openBatch(ordinary);
        session.choices().openCascadeInput(cascade, tick);
        return session.prompts().hasPending() || session.choices().hasDueCascadeInput(cascade);
    }
}
