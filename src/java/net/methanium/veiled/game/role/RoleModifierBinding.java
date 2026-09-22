package net.methanium.veiled.game.role;

import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.GameSession;

public record RoleModifierBinding<T>(T modifier, RoleModifierLifePolicy lifePolicy) {
    public boolean active(GameSession session, GamePlayer owner) {
        return (owner.alive() || lifePolicy == RoleModifierLifePolicy.ALIVE_OR_DEAD)
            && session.characterFunctions(owner);
    }

    public static <T> RoleModifierBinding<T> aliveOnly(T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_ONLY);
    }

    public static <T> RoleModifierBinding<T> persistsAfterDeath(T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_OR_DEAD);
    }
}
