package net.methanium.veiled.game.mechanics.prompt;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.choice.ChoiceRecoveryReason;

public record PromptTimeoutContext(
    GameSession session,
    PendingAbilityPrompt prompt,
    GamePlayer actor,
    AbilityInstance ability,
    ChoiceRecoveryReason reason
) {
    public PromptTimeoutContext(GameSession session, PendingAbilityPrompt prompt, GamePlayer actor, AbilityInstance ability) {
        this(session, prompt, actor, ability, ChoiceRecoveryReason.DEADLINE);
    }
}
