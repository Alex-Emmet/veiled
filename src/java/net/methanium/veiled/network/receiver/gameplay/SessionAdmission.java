package net.methanium.veiled.network.receiver.gameplay;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.server.ServerRuntime;

final class SessionAdmission {
    private SessionAdmission() {}

    private static GameSession handleSession(ServerPlayNetworking.Context context, java.util.UUID matchId) {
        var session = ServerRuntime.get(context.server()).session();
        if (session == null || !session.matchId().value().equals(matchId)) throw new net.methanium.veiled.game.session.error.GameRuleException("STALE_MATCH");
        session.requireParticipant(context.player().getUUID());
        return session;
    }

    static java.util.UUID actionHandle(ServerPlayNetworking.Context context, java.util.UUID matchId, int round, java.util.UUID handle) {
        var session = handleSession(context, matchId);
        return ClientActionHandles.forSession(session).require(session, context.player().getUUID(), round, handle);
    }

    static java.util.UUID promptHandle(ServerPlayNetworking.Context context, java.util.UUID matchId, java.util.UUID handle) {
        var session = handleSession(context, matchId);
        return ClientActionHandles.forSession(session).requirePrompt(session, context.player().getUUID(), handle);
    }

}
