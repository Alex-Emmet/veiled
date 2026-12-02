package net.methanium.veiled.network.receiver.gameplay;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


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
