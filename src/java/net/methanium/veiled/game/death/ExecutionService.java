package net.methanium.veiled.game.death;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.event.GameEvent;

public final class ExecutionService {
    private final GameSession session;
    private final java.util.Deque<ExecutionRecord> pending = new java.util.ArrayDeque<>();
    public ExecutionService(GameSession session) { this.session = session; }

    public ExecutionResolution execute(ExecutionEffect effect) {
        var target = session.player(effect.victim());
        if (!target.alive()) return new ExecutionResolution(null, List.of());
        var role = target.role().definition();
        var roleBeforeExecution = new net.methanium.veiled.game.history.RoleSnapshot(
            role.id(), role.team(), role.archetype());
        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            new DeathRequest(effect.victim(), DeathCause.EXECUTION, List.of(), true)));
        ExecutionRecord execution = new ExecutionRecord(session.round(), session.currentTick(), effect.victim(),
            roleBeforeExecution,
            deaths.isEmpty() ? -1L : deaths.getFirst().batchId(), effect.nominationId());
        session.ledger().execution(session.factContext(), execution);
        pending.addLast(execution);
        if (session.phase() == net.methanium.veiled.game.MatchPhase.MEETING
                && effect.countsTowardMeetingLimit()) {
            session.meeting().registerExecution();
        }
        return new ExecutionResolution(execution, deaths);
    }

    public boolean hasPending() { return !pending.isEmpty(); }

    public List<GameEvent> drainResolved() {
        List<GameEvent> events = new java.util.ArrayList<>();
        for (ExecutionRecord execution : pending) {
            events.add(new GameEvent.PlayerExecuted(execution));
            session.audit("execution_resolved", execution.toString());
        }
        pending.clear();
        return List.copyOf(events);
    }
}
