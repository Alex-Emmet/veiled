package net.methanium.veiled.game.mechanics.death.rules;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public record LethalImmunityContext(GameSession session, GamePlayer owner) {}
