package net.methanium.veiled.game.mechanics.ability.target;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;

public record TargetValidationContext(GameSession session, GamePlayer actor, AbilityInstance ability,
        TargetLifeView lifeView, TargetCheckStage stage, int selectedRound) {
    public TargetValidationContext(GameSession session, GamePlayer actor, AbilityInstance ability) {
        this(session, actor, ability, TargetLifeView.AUTHORITATIVE, TargetCheckStage.SELECTION, session.round());
    }

    public TargetValidationContext(GameSession session, GamePlayer actor, AbilityInstance ability, TargetLifeView lifeView) {
        this(session, actor, ability, lifeView, TargetCheckStage.SELECTION, session.round());
    }

    public boolean alive(UUID playerId) {
        GamePlayer target = session.findPlayer(playerId);
        if (target == null) return false;
        if (lifeView == TargetLifeView.AUTHORITATIVE || playerId.equals(actor.id())) return target.alive();
        return session.presentation().publiclyAlive(playerId);
    }
}
