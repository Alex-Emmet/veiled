package net.methanium.veiled.game.ability;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public interface PlayerListAvailabilityRule extends TargetRule {
    boolean hasLegalTargetList(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec);
}
