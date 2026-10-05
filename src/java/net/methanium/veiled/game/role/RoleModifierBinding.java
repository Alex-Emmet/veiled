package net.methanium.veiled.game.role;

import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.status.StatusFlag;

public record RoleModifierBinding<T>(T modifier, RoleModifierLifePolicy lifePolicy, RoleEffectDudPolicy dudPolicy) {
    public RoleModifierBinding(T modifier, RoleModifierLifePolicy lifePolicy) {
        this(modifier, lifePolicy, RoleEffectDudPolicy.AFFECTED_BY_DUD);
    }

    public boolean active(GameSession session, GamePlayer owner) {
        boolean lifeActive = owner.alive() || lifePolicy == RoleModifierLifePolicy.ALIVE_OR_DEAD;
        return lifeActive && (dudPolicy == RoleEffectDudPolicy.UNAFFECTED
            || !session.statuses().hasFlag(owner, StatusFlag.DUD_ABILITIES));
    }

    public static <T> RoleModifierBinding<T> aliveOnly(T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_ONLY);
    }

    public static <T> RoleModifierBinding<T> persistsAfterDeath(T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_OR_DEAD);
    }

    public static <T> RoleModifierBinding<T> aliveOnlyUnaffected(T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_ONLY, RoleEffectDudPolicy.UNAFFECTED);
    }

    public static <T> RoleModifierBinding<T> persistsAfterDeathUnaffected(T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_OR_DEAD, RoleEffectDudPolicy.UNAFFECTED);
    }
}
