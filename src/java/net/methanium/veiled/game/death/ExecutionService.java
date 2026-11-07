package net.methanium.veiled.game.death;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.event.GameEvent;

public final class ExecutionService {
    private boolean discarded;
    public void discardForGameEnd() { discarded = true; pending.clear(); }
    private final GameSession session;
    private final java.util.Deque<ExecutionRecord> pending = new java.util.ArrayDeque<>();
    public ExecutionService(GameSession session) { this.session = session; }

    public ExecutionResolution execute(ExecutionEffect effect) {
        if (discarded) return new ExecutionResolution(null, List.of());
        var target = session.player(effect.victim());
        if (!target.alive()) return new ExecutionResolution(null, List.of());
        var registrationMatches = session.committedEffects().prepareExecutionRegistrationMatches(target.id());
        var role = target.role().definition();
        var roleBeforeExecution = new net.methanium.veiled.game.history.RoleSnapshot(
            role.id(), target.effectiveTeam(), role.archetype());
        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            new DeathRequest(effect.victim(), DeathCause.EXECUTION, List.of(), true)));
        ExecutionRecord execution = deaths.isEmpty()
            ? ExecutionRecord.prevented(session.round(), session.currentTick(), effect.victim(),
                roleBeforeExecution, effect.nominationId())
            : ExecutionRecord.successful(session.round(), session.currentTick(), effect.victim(),
                roleBeforeExecution, deaths.getFirst().batchId(), effect.nominationId());
        session.ledger().execution(session.factContext(), execution);
        session.committedEffects().commitExecutionRegistrationMatches(execution, registrationMatches);
        pending.addLast(execution);
        if (session.phase() == net.methanium.veiled.game.MatchPhase.MEETING
                && effect.countsTowardMeetingLimit()) {
            session.meeting().registerExecutionAttempt();
        }
        return new ExecutionResolution(execution, deaths);
    }

    public boolean hasPending() { return !pending.isEmpty(); }

    public List<GameEvent> drainResolved() {
        List<GameEvent> events = new java.util.ArrayList<>();
        for (ExecutionRecord execution : pending) {
            session.audit("execution_resolved", execution.toString());
            if (execution.died()) events.add(new GameEvent.PlayerExecuted(execution));
        }
        pending.clear();
        return List.copyOf(events);
    }
}
