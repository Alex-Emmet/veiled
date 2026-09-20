package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;

public record AbilityAvailabilityContext(GameSession session, GamePlayer actor,
        AbilityInstance ability, GameEvent event) {}
