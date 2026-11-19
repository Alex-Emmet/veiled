package net.methanium.veiled.network.receiver.common;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class ParticipantSessionAccess {
    private ParticipantSessionAccess() {}

    public static GameSession require(MinecraftServer server, UUID matchId, UUID playerId) {
        GameSession session = ServerRuntime.get(server).session();
        if (session == null || !session.matchId().value().equals(matchId)) throw new IllegalStateException("Match is not active");
        session.requireParticipant(playerId);
        return session;
    }

    public static GameSession requirePhysical(ServerPlayer player, UUID matchId) {
        var manager = ServerRuntime.get(player.level().getServer());
        GameSession session = require(player.level().getServer(), matchId, player.getUUID());
        if (!MatchPhysicalAccess.mutation(manager, session, player)) {
            throw new IllegalStateException("Item interaction unavailable");
        }
        return session;
    }
}
