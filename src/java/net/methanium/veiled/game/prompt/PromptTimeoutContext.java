package net.methanium.veiled.game.prompt;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.player.GamePlayer;

public record PromptTimeoutContext(
    GameSession session,
    PendingAbilityPrompt prompt,
    GamePlayer actor,
    AbilityInstance ability,
    boolean administrativeRecovery
) {
    public PromptTimeoutContext(GameSession session, PendingAbilityPrompt prompt, GamePlayer actor, AbilityInstance ability) {
        this(session, prompt, actor, ability, false);
    }
}
