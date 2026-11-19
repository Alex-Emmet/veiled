package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.status.StatusFlag;

public record RoleModifierBinding<T>(T modifier, RoleModifierLifePolicy lifePolicy,
        RoleEffectDudPolicy dudPolicy, String id) {

    public RoleModifierBinding {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Role modifier ID is required");
    }

    public boolean active(GameSession session, GamePlayer owner) {
        boolean lifeActive = owner.alive() || lifePolicy == RoleModifierLifePolicy.ALIVE_OR_DEAD;
        return lifeActive && (dudPolicy == RoleEffectDudPolicy.UNAFFECTED
            || !session.statuses().hasFlag(owner, StatusFlag.DUD_ABILITIES));
    }

    public static <T> RoleModifierBinding<T> aliveOnly(String id, T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_ONLY,
            RoleEffectDudPolicy.AFFECTED_BY_DUD, id);
    }

    public static <T> RoleModifierBinding<T> persistsAfterDeath(String id, T modifier) {
        return new RoleModifierBinding<>(modifier, RoleModifierLifePolicy.ALIVE_OR_DEAD,
            RoleEffectDudPolicy.AFFECTED_BY_DUD, id);
    }

}
