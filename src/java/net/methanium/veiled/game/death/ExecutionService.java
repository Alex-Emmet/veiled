package net.methanium.veiled.game.death;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.action.ExecutionEffect;
import net.methanium.veiled.game.history.ExecutionRecord;

public final class ExecutionService {
    private final GameSession session;
    public ExecutionService(GameSession session) { this.session = session; }

    public List<DeathRecord> execute(ExecutionEffect effect) {
        List<DeathRecord> deaths = session.deaths().resolve(List.of(
            new DeathRequest(effect.victim(), DeathCause.EXECUTION, List.of(), false)));
        if (deaths.isEmpty()) return List.of();
        session.ledger().execution(session.factContext(), new ExecutionRecord(session.round(), session.currentTick(), effect.victim(),
            deaths.getFirst().victimRole(), deaths.getFirst().batchId()));
        if (session.phase() == net.methanium.veiled.game.MatchPhase.MEETING
                && effect.countsTowardMeetingLimit()) {
            session.meeting().registerExecution();
        }
        return deaths;
    }
}
