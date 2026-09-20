package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;

@FunctionalInterface
public interface EventRule {
    boolean matches(GameSession session, GamePlayer owner, AbilityInstance ability, GameEvent event);
}
