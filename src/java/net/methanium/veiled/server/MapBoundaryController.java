package net.methanium.veiled.server;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.map.RuntimeMap;
import net.minecraft.server.MinecraftServer;

public final class MapBoundaryController {
    private MapBoundaryController() {}

    public static void enforce(MinecraftServer server, GameSession session, RuntimeMap runtime) {
        if (session.phase() != MatchPhase.FREE_DAY) return;
        var map = runtime.definition();
        var area = map.playArea();
        if (area == null) return;
        var boundary = new net.methanium.veiled.map.HorizontalRegion(area.centerX(), area.centerZ(), area.radius());
        for (var participant : session.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            if (player == null) continue;
            if (player.level() != runtime.level() || !boundary.contains(player.getX(), player.getZ())
                    || !map.verticalBounds().contains(player.getY())) {
                MinecraftPlayerAdapter.teleport(player, runtime.level(), map.daySpawn());
            }
        }
    }
}
