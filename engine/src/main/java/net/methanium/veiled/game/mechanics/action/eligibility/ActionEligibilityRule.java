package net.methanium.veiled.game.mechanics.action.eligibility;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

@FunctionalInterface
public interface ActionEligibilityRule {
    boolean blocks(GameSession session, GamePlayer actor, AbilityInstance ability);
}
