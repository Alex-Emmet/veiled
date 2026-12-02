package net.methanium.veiled.game.mechanics.ability.event;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;

@FunctionalInterface
public interface EventRule {
    boolean matches(GameSession session, GamePlayer owner, AbilityInstance ability, GameEvent event);
}
