package net.methanium.veiled.game.mechanics.death.rules;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleInstance;

public record DeathInterceptionContext(GameSession session, GamePlayer owner, RoleInstance role) {
    public DeathInterceptionContext(GameSession session) {
        this(session, null, null);
    }
}
