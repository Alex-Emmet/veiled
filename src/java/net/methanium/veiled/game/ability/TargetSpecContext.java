package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public record TargetSpecContext(GameSession session, GamePlayer actor, AbilityInstance ability) {}
