package net.methanium.veiled.game.knowledge.information.registration;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public record RegistrationContext(GameSession session, UUID observer, GamePlayer subject) {}
