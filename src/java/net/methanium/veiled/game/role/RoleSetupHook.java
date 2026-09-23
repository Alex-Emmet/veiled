package net.methanium.veiled.game.role;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

@FunctionalInterface
public interface RoleSetupHook {
    void initialSetup(GameSession session, GamePlayer player, RoleInstance role);

    default void onTransformInto(GameSession session, GamePlayer player, RoleInstance role) {}
}
