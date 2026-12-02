package net.methanium.veiled.server.runtime;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.MinecraftServer;

// Collision keeps bodies inside the free-day map; this pass reconciles policy and recovers poses collision cannot prevent.
public final class MapBoundaryController {
    private MapBoundaryController() {}

    public static void enforce(MinecraftServer server, GameSession session, RuntimeMap runtime) {
        var boundaries = ServerRuntime.get(server).boundaries();
        boundaries.refreshAll();
        if (session.phase() != MatchPhase.FREE_DAY) return;
        var map = runtime.definition();
        var area = map.playArea();
        if (area == null) return;
        for (var participant : session.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            if (player == null) continue;
            boolean inside = player.level() == runtime.level() && net.methanium.veiled.server.spatial.ServerBoundaryCollision.acceptsPose(boundaries.collisionPlan(player), player);
            session.positionController().enforceBoundary(participant.id(), inside, map.daySpawn());
        }
    }
}
