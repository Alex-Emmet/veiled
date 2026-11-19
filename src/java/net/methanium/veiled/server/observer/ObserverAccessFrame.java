package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.audience.ObserverEntry;

public record ObserverAccessFrame(UUID roomEpoch, GameSession session, ObserverEntry entry,
        boolean currentConnection, boolean currentMatchLevel, boolean evacuationPending,
        boolean matchTerminating, boolean administrativePermission) {}
