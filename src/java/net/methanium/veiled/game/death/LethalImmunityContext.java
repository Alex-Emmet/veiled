package net.methanium.veiled.game.death;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public record LethalImmunityContext(GameSession session, GamePlayer owner) {}
