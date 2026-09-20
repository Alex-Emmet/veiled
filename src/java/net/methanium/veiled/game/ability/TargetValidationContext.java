package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public record TargetValidationContext(GameSession session, GamePlayer actor, AbilityInstance ability) {}
