package net.methanium.veiled.game.role;

import net.methanium.veiled.game.player.GamePlayer;

public record RoleModifierBinding<T>(T modifier, RoleModifierLifePolicy lifePolicy) {
    public boolean active(GamePlayer owner) {
        return owner.alive() || lifePolicy == RoleModifierLifePolicy.ALIVE_OR_DEAD;
    }

    public static <T> RoleModifierBinding<T> aliveOnly(T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_ONLY);
    }

    public static <T> RoleModifierBinding<T> persistsAfterDeath(T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_OR_DEAD);
    }
}
