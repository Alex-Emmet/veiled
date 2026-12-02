package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.audience.ObserverEntry;

public record ObserverAccessFrame(UUID roomEpoch, GameSession session, ObserverEntry entry,
        boolean currentConnection, boolean currentMatchLevel, boolean evacuationPending,
        boolean matchTerminating, boolean administrativePermission) {
    boolean authorized() {
        return session != null && currentConnection && currentMatchLevel && !evacuationPending
            && !matchTerminating && !session.finished() && entry != null && entry.matchId().equals(session.matchId())
            && (!entry.administrative() || administrativePermission);
    }

    public boolean matches(UUID room, UUID match, UUID association) {
        return authorized() && roomEpoch.equals(room) && session.matchId().value().equals(match)
            && entry.observerSessionId().equals(association);
    }
}
