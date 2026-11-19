package net.methanium.veiled.server.runtime;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.MinecraftServer;

public final class MapBoundaryController {
    private MapBoundaryController() {}

    public static void enforce(MinecraftServer server, GameSession session, RuntimeMap runtime) {
        if (session.phase() != MatchPhase.FREE_DAY) return;
        var map = runtime.definition();
        var area = map.playArea();
        if (area == null) return;
        for (var participant : session.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            if (player == null) continue;
            boolean inside = player.level() == runtime.level() && area.contains(player.getX(), player.getZ())
                && map.verticalBounds().contains(player.getY());
            session.positionController().enforceBoundary(participant.id(), inside, map.daySpawn(), session.currentTick());
        }
    }
}
