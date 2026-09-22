package net.methanium.veiled.game.ability;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.player.GamePlayer;

public record TargetValidationContext(GameSession session, GamePlayer actor, AbilityInstance ability,
        TargetLifeView lifeView) {
    public TargetValidationContext(GameSession session, GamePlayer actor, AbilityInstance ability) {
        this(session, actor, ability, TargetLifeView.AUTHORITATIVE);
    }

    public boolean alive(UUID playerId) {
        GamePlayer target = session.findPlayer(playerId);
        if (target == null) return false;
        if (lifeView == TargetLifeView.AUTHORITATIVE || playerId.equals(actor.id())) return target.alive();
        return session.presentation().publiclyAlive(playerId);
    }
}
