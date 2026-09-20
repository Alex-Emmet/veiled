package net.methanium.veiled.game.role;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

@FunctionalInterface
public interface RoleSetupHook {
    void setup(GameSession session, GamePlayer player, RoleInstance role);
}
