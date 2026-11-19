package net.methanium.veiled.server.lifecycle;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalAccessService;
import net.methanium.veiled.infrastructure.acoustic.access.MatchPortalStateController;
import net.methanium.veiled.infrastructure.world.preparation.PreparedMatchRuntime;
import net.methanium.veiled.map.runtime.RuntimeMap;

public record ActiveMatch(GameSession session, PreparedMatchRuntime runtime,
        MatchPortalAccessService portalAccess, MatchPortalStateController portalStates) {
    public ActiveMatch(GameSession session, PreparedMatchRuntime runtime) { this(session, runtime, null, null); }
    public RuntimeMap runtimeMap() { return runtime.world(); }
}
