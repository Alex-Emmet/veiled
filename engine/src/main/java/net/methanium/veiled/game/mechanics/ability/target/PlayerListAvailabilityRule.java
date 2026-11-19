package net.methanium.veiled.game.mechanics.ability.target;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public interface PlayerListAvailabilityRule extends TargetRule {
    boolean hasLegalTargetList(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec);
}
