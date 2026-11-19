package net.methanium.veiled.game.mechanics.ability.availability;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;

public record AbilityAvailabilityContext(GameSession session, GamePlayer actor,
        AbilityInstance ability, GameEvent event) {}
