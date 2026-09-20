package net.methanium.veiled.game.information.registration;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public record RegistrationContext(GameSession session, UUID observer, GamePlayer subject) {}
