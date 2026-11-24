package net.methanium.veiled.server.match;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.minecraft.server.level.ServerPlayer;

/** House ownership comes from seat assignments, not voice-chat rooms. */
public final class HouseOccupancyTracker {
    private static final Map<ServerPlayer, Boolean> teleports = new WeakHashMap<>();
    public static void teleported(ServerPlayer player) { teleports.put(player, true); }

    private List<GamePlayer> seats;
    private HouseRegionIndex houses;

    public void tick(GameSession session, MinecraftMatchHost host) {
        var current = session.playersBySeat();
        if (seats != current) {
            houses = new HouseRegionIndex(session, current);
            seats = current;
        }

        for (var visitor : current) {
            var player = host.player(visitor.id());
            if (player == null || player.level() != host.runtimeLevel()) {
                session.houseEntries().forget(visitor.id());
                continue;
            }
            var owner = houses.owner(player.getX(), player.getY(), player.getZ());
            session.houseEntries().sample(visitor.id(), owner, teleports.remove(player) == null);
        }
    }
}
