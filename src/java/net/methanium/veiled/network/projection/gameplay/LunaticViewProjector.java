package net.methanium.veiled.network.projection.gameplay;

import net.methanium.veiled.game.session.state.*;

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


import java.util.*;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticDecisionKey;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

public final class LunaticViewProjector {
    private static final Map<GameSession, LunaticViewProjector> MATCHES = new WeakHashMap<>();
    public static LunaticViewProjector forSession(GameSession session) {
        return MATCHES.computeIfAbsent(session, ignored -> new LunaticViewProjector());
    }
    private final Map<UUID, Map<LunaticDecisionKey, UUID>> ids = new HashMap<>();
    private int round = -1;

    public List<LunaticDecisionView> decisionsFor(GameSession session, UUID viewer) {
        if (round != session.round()) { ids.clear(); round = session.round(); }
        var handles = ids.computeIfAbsent(viewer, ignored -> new HashMap<>());
        return session.lunaticObservations().deliveredDecisionsFor(viewer, session.round()).stream().map(value ->
            new LunaticDecisionView(handles.computeIfAbsent(value.key(), ignored -> UUID.randomUUID()),
                value.key().source().playerId(), value.key().round(), value.revision(), value.apparentAbilityId(),
                value.actionNameKey(), value.presentationId(), value.state(), value.locked(),
                value.target() == null ? null : AbilityTargetData.from(value.target()), value.killBadgeTargets())).toList();
    }
}
