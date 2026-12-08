package net.methanium.veiled.network.projection.gameplay;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticDecisionKey;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.view.gameplay.participant.LunaticDecisionView;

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
