package net.methanium.veiled.network;

import java.util.*;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.information.lunatic.LunaticDecisionKey;
import net.methanium.veiled.network.view.*;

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
