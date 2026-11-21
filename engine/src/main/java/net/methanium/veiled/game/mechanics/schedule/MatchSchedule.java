package net.methanium.veiled.game.mechanics.schedule;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.event.GameEvents;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;

public final class MatchSchedule {
    private final GameSession session;
    private final List<MatchCommitment> commitments = new ArrayList<>();
    private final java.util.Map<String, Integer> occurrences = new java.util.HashMap<>();
    private PhaseOccurrence current;
    private long sequence;
    private boolean terminalObservationsDelivered;

    public MatchSchedule(GameSession session) { this.session = session; }
    private UUID nextId() {
        return UUID.nameUUIDFromBytes((session.matchId() + ":commitment:" + sequence++)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public void observe(Observation observation) {
        boolean delayed = session.ledger().timeline().stream().map(fact -> fact.value())
            .anyMatch(fact -> fact instanceof ObservationDelay delay && delay.recipient().equals(observation.observer())
                && delay.sourceRound() == session.round());
        commitments.add(new ScheduledObservation(nextId(), PhaseOccurrence.morning(session.round() + (delayed ? 2 : 1)), observation));
    }

    public void deliverMorning(int round) {
        var due = commitments.stream().filter(ScheduledObservation.class::isInstance).map(ScheduledObservation.class::cast)
            .filter(item -> item.due().round() <= round).toList();
        deliver(due);
    }

    public void deliverTerminalObservations(int finalRound) {
        if (terminalObservationsDelivered) return;
        var due = commitments.stream().filter(ScheduledObservation.class::isInstance)
            .map(ScheduledObservation.class::cast)
            .filter(item -> item.due().round() <= finalRound + 1).toList();
        deliver(due);
        terminalObservationsDelivered = true;
    }

    private void deliver(java.util.List<ScheduledObservation> due) {
        for (ScheduledObservation item : due) {
            session.information().deliverStoredOnce(item.commitmentId(), item.observation());
            commitments.remove(item);
        }
    }

    public PhaseOccurrence occurrence() {
        String segment = session.phase() == MatchPhase.MEETING ? session.meeting().state().name() : session.phase().name();
        if (current == null || current.round() != session.round() || current.phase() != session.phase()
                || !current.segment().equals(segment)) {
            var previous = current;
            String key = session.round() + ":" + session.phase() + ":" + segment;
            int ordinal = occurrences.merge(key, 1, Integer::sum) - 1;
            current = new PhaseOccurrence(session.round(), session.phase(), segment, ordinal);
            if (previous != null && session.outcome() == null && previous.round() == session.round()
                    && previous.phase() == session.phase()) settleDeaths(previous);
        }
        return current;
    }

    public ScheduledDeath postpone(DeathRequest request) {
        PhaseOccurrence origin = request.cause() == net.methanium.veiled.game.mechanics.death.model.DeathCause.EXECUTION
            ? PhaseOccurrence.execution(session.round())
            : session.phase() == MatchPhase.NIGHT_RESOLUTION || session.phase() == MatchPhase.NIGHT_SELECTION
                ? PhaseOccurrence.lethal(session.round()) : occurrence();
        return new ScheduledDeath(nextId(), origin.nextDay(), origin, request);
    }

    public void add(ScheduledDeath death) {
        commitments.add(death);
        session.ledger().causalFact(session.factContext(), death);
    }

    public void retireDeath(UUID player) {
        commitments.removeIf(item -> item instanceof ScheduledDeath death && death.request().victim().equals(player));
    }

    // Committed night effects, including postponed deaths, follow every skipped night boundary.
    public PhaseOccurrence effectiveDue(PhaseOccurrence due) {
        if (due.phase() != MatchPhase.NIGHT_RESOLUTION) return due;
        while (session.nightDeferrals().wasDeferred(due.round())) due = due.nextDay();
        return due;
    }

    public boolean isDue(PhaseOccurrence due, PhaseOccurrence boundary) {
        var effective = effectiveDue(due);
        return effective.phase() == boundary.phase() && effective.segment().equals(boundary.segment())
            && (effective.round() < boundary.round()
                || effective.round() == boundary.round() && effective.ordinal() <= boundary.ordinal());
    }

    public void settleDeaths(PhaseOccurrence occurrence) {
        var due = commitments.stream().filter(ScheduledDeath.class::isInstance).map(ScheduledDeath.class::cast)
            .filter(item -> isDue(item.due(), occurrence)).toList();
        finalizeDeaths(due);
    }

    /** A skipped subphase cannot postpone an already committed death indefinitely. */
    public boolean endPhase() {
        var due = commitments.stream().filter(ScheduledDeath.class::isInstance).map(ScheduledDeath.class::cast)
            .filter(item -> effectiveDue(item.due()).round() <= session.round()
                && item.due().phase() == session.phase()).toList();
        finalizeDeaths(due);
        return !due.isEmpty();
    }

    private void finalizeDeaths(List<ScheduledDeath> due) {
        commitments.removeAll(due);
        if (!due.isEmpty()) {
            var deaths = session.deaths().finalizeResolved(due.stream().map(ScheduledDeath::request).toList());
            var facts = session.ledger().timeline();
            for (var commitment : due) {
                var affected = facts.stream().filter(fact -> fact.value() instanceof net.methanium.veiled.game.mechanics.death.model.DeathRecord death
                    && deaths.contains(death) && death.victim().equals(commitment.request().victim())).map(net.methanium.veiled.game.history.RecordedFact::id).toList();
                var player = session.findPlayer(commitment.request().victim());
                if (!affected.isEmpty() && player != null) session.ledger().causalFact(session.factContext(),
                    new net.methanium.veiled.game.history.action.ResultContextRecord(net.methanium.veiled.game.history.action.ResultContextRecord.Kind.DEATH_DEFERRED,
                        net.methanium.veiled.game.history.role.HistoricalIdentity.from(player), List.of(),
                        java.util.stream.Stream.concat(affected.stream(), facts.stream().filter(fact -> fact.value().equals(commitment))
                            .map(net.methanium.veiled.game.history.RecordedFact::id)).toList(), ""));
            }
            var events = new ArrayList<net.methanium.veiled.game.mechanics.event.GameEvent>(GameEvents.forDeaths(deaths));
            for (var death : deaths) {
                if (death.cause() != net.methanium.veiled.game.mechanics.death.model.DeathCause.EXECUTION) continue;
                var origin = due.stream().map(ScheduledDeath::request)
                    .filter(request -> request.victim().equals(death.victim()) && request.executionOrigin() != null)
                    .findFirst().orElseThrow().executionOrigin();
                var execution = net.methanium.veiled.game.history.life.ExecutionRecord.successfulWithOrigin(session.round(), session.currentTick(),
                    death.victim(), death.victimRole(), death.batchId(), origin);
                session.ledger().execution(session.factContext(), execution);
                events.add(new net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted(execution));
            }
            session.resolution().enqueueBatch(events);
            session.resolution().pump();
        }
    }

    public List<MatchCommitment> pending() { return List.copyOf(commitments); }
    public void clear() { commitments.clear(); occurrences.clear(); current = null; terminalObservationsDelivered = false; }
}
