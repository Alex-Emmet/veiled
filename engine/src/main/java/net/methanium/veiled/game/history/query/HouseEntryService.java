package net.methanium.veiled.game.history.query;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.action.HouseEnteredRecord;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;

/** Input port for trusted server movement samples, never client-reported entries. */
public final class HouseEntryService {
    private record Occupancy(UUID owner, int day) {}
    private final GameSession session;
    private final Map<UUID, Occupancy> previous = new HashMap<>();
    public HouseEntryService(GameSession session) { this.session = session; }

    public void sample(UUID visitor, UUID owner, boolean continuousMovement) {
        session.requireParticipant(visitor);
        if (owner != null) session.requireParticipant(owner);
        if (session.phase() != MatchPhase.FREE_DAY) { previous.remove(visitor); return; }
        var current = new Occupancy(owner, session.round());
        var before = previous.put(visitor, current);
        if (!continuousMovement || before == null || before.day() != current.day() || owner == null
                || owner.equals(before.owner()) || owner.equals(visitor)) return;
        session.ledger().causalFact(session.factContext(), new HouseEnteredRecord(
            session.round(), session.currentTick(), visitor, owner));
    }

    public void forget(UUID visitor) { previous.remove(visitor); }
}
