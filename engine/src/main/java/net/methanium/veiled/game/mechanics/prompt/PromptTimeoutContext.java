package net.methanium.veiled.game.mechanics.prompt;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.participant.player.GamePlayer;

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
