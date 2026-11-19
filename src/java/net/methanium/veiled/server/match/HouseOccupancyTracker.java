package net.methanium.veiled.server.match;

import net.methanium.veiled.game.session.state.*;

import java.util.Map;
import java.util.WeakHashMap;
import net.methanium.veiled.game.session.state.GameSession;
import net.minecraft.server.level.ServerPlayer;

/** House ownership comes from seat assignments, not voice-chat rooms. */
public final class HouseOccupancyTracker {
    private static final Map<ServerPlayer, Boolean> teleports = new WeakHashMap<>();
    public static void teleported(ServerPlayer player) { teleports.put(player, true); }

    public void tick(GameSession session, MinecraftMatchHost host) {
        for (var visitor : session.playersBySeat()) {
            var player = host.player(visitor.id());
            if (player == null || player.level() != host.runtimeLevel()) {
                session.houseEntries().forget(visitor.id());
                continue;
            }
            var owner = session.playersBySeat().stream().filter(candidate -> session.slot(candidate).house().target()
                .contains(player.getX(), player.getY(), player.getZ())).map(candidate -> candidate.id()).findFirst().orElse(null);
            session.houseEntries().sample(visitor.id(), owner, teleports.remove(player) == null);
        }
    }
}
