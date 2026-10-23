package net.methanium.veiled.server.audience;

import java.util.UUID;
import net.methanium.veiled.game.MatchId;

public record ObserverEntry(UUID playerId, MatchId matchId, ObserverMode mode) {
    public boolean administrative() { return mode == ObserverMode.ADMIN; }
}
