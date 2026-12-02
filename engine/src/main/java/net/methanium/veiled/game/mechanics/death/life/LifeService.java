package net.methanium.veiled.game.mechanics.death.life;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import java.util.Optional;

public final class LifeService {
    private final GameSession session;

    public LifeService(GameSession session) { this.session = session; }

    public Optional<net.methanium.veiled.game.mechanics.event.GameEvent.PlayerRevived> revive(UUID playerId) {
        var player = session.player(playerId);
        if (player.alive()) return Optional.empty();
        player.revive();
        session.actions().reconcilePlayer(player);
        session.lunaticObservations().revived(playerId);
        session.audit("revive", playerId.toString());
        session.onPlayerRevived(playerId);
        return Optional.of(new net.methanium.veiled.game.mechanics.event.GameEvent.PlayerRevived(playerId));
    }
}
