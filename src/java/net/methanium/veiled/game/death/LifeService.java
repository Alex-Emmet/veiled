package net.methanium.veiled.game.death;

import java.util.UUID;

import net.methanium.veiled.game.GameSession;
import java.util.Optional;

public final class LifeService {
    private final GameSession session;

    public LifeService(GameSession session) { this.session = session; }

    public Optional<net.methanium.veiled.game.event.GameEvent.PlayerRevived> revive(UUID playerId) {
        var player = session.player(playerId);
        if (player.alive()) return Optional.empty();
        player.revive();
        session.lunaticObservations().revived(playerId);
        session.audit("revive", playerId.toString());
        session.onPlayerRevived(playerId);
        return Optional.of(new net.methanium.veiled.game.event.GameEvent.PlayerRevived(playerId));
    }
}
