package net.methanium.veiled.server.audience;

import net.methanium.veiled.audience.ObserverMode;

import net.methanium.veiled.game.session.state.*;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchId;

public record ObserverEntry(UUID playerId, MatchId matchId, ObserverMode mode, UUID observerSessionId) {
    public ObserverEntry {
        Objects.requireNonNull(playerId);
        Objects.requireNonNull(matchId);
        Objects.requireNonNull(mode);
        Objects.requireNonNull(observerSessionId);
    }
    public boolean administrative() { return mode == ObserverMode.ADMIN; }
}
