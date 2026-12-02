package net.methanium.veiled.game.mechanics.schedule;

import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;

import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

import net.methanium.veiled.game.mechanics.resolution.ExactWork;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.life.ExecutionOrigin;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;

public final class MatchSchedule {
    private final GameSession session;
    private final java.util.NavigableMap<Long, MatchCommitment> commitments = new java.util.TreeMap<>();
    private final java.util.Map<UUID, Long> orderById = new java.util.HashMap<>();
    private final java.util.Map<MatchPhase, java.util.NavigableMap<Long, RecordedFact<ScheduledDeath>>> deathsByPhase = new java.util.EnumMap<>(MatchPhase.class);
    private final java.util.Map<Boundary, Settlement> settlements = new java.util.LinkedHashMap<>();
    private long nextOrder;
    private record Boundary(PhaseOccurrence leaving, PhaseOccurrence entering, boolean phaseExit) {}
    private record Segment(int round, MatchPhase phase, String name) {}
    private final java.util.Map<Segment, Integer> nextOrdinals = new java.util.HashMap<>();
    private Segment currentSegment;
    private PhaseOccurrence current;
    private long sequence;
    private boolean terminalObservationsDelivered;

    public MatchSchedule(GameSession session) { this.session = session; }
    private UUID nextId() {
        return UUID.nameUUIDFromBytes((session.matchId() + ":commitment:" + sequence++)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public void observe(Observation observation) {
        boolean delayed = session.ledger().factValues(ObservationDelay.class).stream()
            .anyMatch(delay -> delay.recipient().equals(observation.observer())
                && delay.sourceRound() == session.round());
        addCommitment(new ScheduledObservation(nextId(), PhaseOccurrence.morning(session.round() + (delayed ? 2 : 1)), observation));
    }

    public void deliverMorning(int round) {
        var due = commitments.values().stream().filter(ScheduledObservation.class::isInstance).map(ScheduledObservation.class::cast)
            .filter(item -> item.due().round() <= round).toList();
        deliver(due);
    }

    public void deliverTerminalObservations(int finalRound) {
        if (terminalObservationsDelivered) return;
        var due = commitments.values().stream().filter(ScheduledObservation.class::isInstance)
            .map(ScheduledObservation.class::cast)
            .filter(item -> item.due().round() <= finalRound + 1).toList();
        deliver(due);
        terminalObservationsDelivered = true;
    }

    private void deliver(java.util.List<ScheduledObservation> due) {
        for (ScheduledObservation item : due) {
            session.information().deliverStoredOnce(item.commitmentId(), item.observation());
            removeCommitment(item);
        }
    }

    public PhaseOccurrence occurrence() {
        var segment = segment();
        return segment.equals(currentSegment) ? current : nextOccurrence(segment);
    }

    public void advanceOccurrence() {
        var segment = segment();
        if (segment.equals(currentSegment)) return;

        var previous = current;
        var next = nextOccurrence(segment);
        nextOrdinals.put(segment, Math.incrementExact(next.ordinal()));
        currentSegment = segment;
        current = next;
        if (previous != null && session.outcome() == null && previous.round() == next.round()
                && previous.phase() == next.phase()) settleDeaths(previous);
    }

    private Segment segment() {
        var phase = session.phase();
        return new Segment(session.round(), phase, phase == MatchPhase.MEETING ? session.meeting().state().name() : phase.name());
    }

    private PhaseOccurrence nextOccurrence(Segment segment) {
        return new PhaseOccurrence(segment.round(), segment.phase(), segment.name(), nextOrdinals.getOrDefault(segment, 0));
    }

    public ScheduledDeath postpone(DeathRequest request) {
        PhaseOccurrence origin = request.cause() == net.methanium.veiled.game.mechanics.death.model.DeathCause.EXECUTION
            ? PhaseOccurrence.execution(session.round())
            : session.phase() == MatchPhase.NIGHT_RESOLUTION || session.phase() == MatchPhase.NIGHT_SELECTION
                ? PhaseOccurrence.lethal(session.round()) : occurrence();
        return new ScheduledDeath(nextId(), origin.nextDay(), origin, request);
    }

    public void add(ScheduledDeath death) {
        long order = addCommitment(death);
        var fact = session.ledger().recordFact(session.factContext(), death);
        deathsByPhase.computeIfAbsent(death.due().phase(), ignored -> new java.util.TreeMap<>()).put(order, fact);
    }

    public void retireDeath(UUID player) {
        var retired = commitments.values().stream().filter(item -> item instanceof ScheduledDeath death
            && death.request().victim().equals(player)).toList();
        retired.forEach(this::removeCommitment);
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

    private long addCommitment(MatchCommitment commitment) {
        if (orderById.containsKey(commitment.commitmentId())) throw new IllegalStateException("Duplicate schedule commitment");
        long order = nextOrder++;
        commitments.put(order, commitment);
        orderById.put(commitment.commitmentId(), order);
        return order;
    }

    private void removeCommitment(MatchCommitment commitment) {
        Long order = orderById.remove(commitment.commitmentId());
        if (order == null) return;
        commitments.remove(order);
        if (commitment instanceof ScheduledDeath death) deathsByPhase.get(death.due().phase()).remove(order);
    }

    public void settleDeaths(PhaseOccurrence occurrence) {
        settle(new Boundary(occurrence, occurrence, false));
    }

    public boolean endPhase() { return endPhase(occurrence()); }

    public boolean endPhase(PhaseOccurrence entering) {
        return settle(new Boundary(occurrence(), entering, true)).matured();
    }

    private Settlement settle(Boundary boundary) {
        Settlement settlement = settlements.get(boundary);
        if (settlement == null) {
            settlement = new Settlement(boundary);
            settlements.put(boundary, settlement);
            if (!settlement.complete()) session.resolution().enqueueChoiceEvaluation(settlement, () -> {});
        }
        session.resolution().pump();
        return settlement;
    }

    private final class Settlement extends ExactWork.Cancellable<List<AbilityResolution>> {
        private final Boundary boundary;
        private final long highWater = nextOrder - 1;
        private java.util.NavigableMap<Long, ScheduledDeath> admitted = new java.util.TreeMap<>();
        private SegmentedList.Builder<RecordedFact<ScheduledDeath>> due;
        private SegmentedList.Builder<DeathRequest> requests;
        private long scanned = -1;
        private boolean scannedAll;
        private boolean complete;
        private boolean matured;
        private List<AbilityResolution> result;
        private ExactWork<List<AbilityResolution>> work;

        private Settlement(Boundary boundary) {
            super("Phase settlement was cancelled");
            this.boundary = boundary;
            var index = deathsByPhase.get(boundary.leaving().phase());
            if (index == null || index.isEmpty()) {
                scannedAll = true;
                complete = true;
                result = List.of();
                admitted = null;
            }
        }

        @Override
        protected boolean advanceActive(ResolutionWorkBudget budget) {
            if (complete) return true;
            var index = deathsByPhase.get(boundary.leaving().phase());
            while (!scannedAll) {
                var next = index == null ? null : index.higherEntry(scanned);
                if (next == null || next.getKey() > highWater) {
                    scannedAll = true;
                    break;
                }
                if (!budget.trySpend()) return false;
                var fact = next.getValue();
                ScheduledDeath commitment = fact.value();
                scanned = next.getKey();
                boolean matches = boundary.phaseExit()
                    ? effectiveDue(commitment.due()).round() <= boundary.leaving().round()
                    : isDue(commitment.due(), boundary.leaving());
                if (!matches) continue;
                admitted.put(next.getKey(), commitment);
                if (!matured) {
                    matured = true;
                    due = new SegmentedList.Builder<>();
                    requests = new SegmentedList.Builder<>();
                }
                due.add(fact);
                requests.add(commitment.request());
                removeCommitment(commitment);
            }
            if (work == null) {
                if (!budget.trySpend()) return false;
                work = matured ? finalizeDeaths(due.seal(), requests.seal()) : ExactWork.completed(List.of());
                due = null;
                requests = null;
            }
            if (!work.advance(budget)) return false;
            result = work.completedValue();
            complete = true;
            admitted = null;
            work = null;
            return true;
        }

        @Override
        protected void cancelPending() {
            if (work != null) work.cancel();
        }

        boolean matured() { return matured; }
        boolean complete() { return complete; }

        @Override
        public List<AbilityResolution> completedValue() {
            if (!complete) throw new IllegalStateException("Phase settlement is incomplete");
            return result;
        }
    }

    private ExactWork<List<AbilityResolution>> finalizeDeaths(
            List<RecordedFact<ScheduledDeath>> due, List<DeathRequest> requests) {
        record CommittedDeath(long factId, ExecutionOrigin executionOrigin) {}
        var committed = new java.util.HashMap<UUID, CommittedDeath>();
        return session.deaths().beginFinalizeResolved(requests, (request, id) ->
                committed.put(request.victim(), new CommittedDeath(id, request.executionOrigin())))
            .then(deaths -> {
                var events = new ArrayList<net.methanium.veiled.game.mechanics.event.GameEvent>();
                if (!deaths.isEmpty()) events.add(new net.methanium.veiled.game.mechanics.event.GameEvent.DeathsFinalized(deaths));
                return ExactWork.forEach(due, fact -> {
                    var victim = fact.value().request().victim();
                    var death = committed.get(victim);
                    var player = session.findPlayer(victim);
                    if (death != null && player != null) session.ledger().causalFact(session.factContext(),
                        new net.methanium.veiled.game.history.action.ResultContextRecord(net.methanium.veiled.game.history.action.ResultContextRecord.Kind.DEATH_DEFERRED,
                            net.methanium.veiled.game.history.role.HistoricalIdentity.from(player), List.of(),
                            List.of(death.factId(), fact.id()), ""));
                }).then(ignored -> ExactWork.forEach(deaths,
                    death -> events.add(new net.methanium.veiled.game.mechanics.event.GameEvent.PlayerDied(death))))
                    .then(ignored -> ExactWork.forEach(deaths, death -> {
                        if (death.cause() != DeathCause.EXECUTION) return;
                        var origin = java.util.Objects.requireNonNull(committed.get(death.victim()).executionOrigin());
                        var execution = net.methanium.veiled.game.history.life.ExecutionRecord.successfulWithOrigin(session.round(), session.currentTick(),
                            death.victim(), death.victimRole(), death.batchId(), origin);
                        session.ledger().execution(session.factContext(), execution);
                        events.add(new net.methanium.veiled.game.mechanics.event.GameEvent.PlayerExecuted(execution));
                    })).map(ignored -> {
                        session.resolution().enqueueBatch(events);
                        return List.<AbilityResolution>of();
                    });
            });
    }

    public List<MatchCommitment> pending() {
        var pending = new java.util.TreeMap<Long, MatchCommitment>(commitments);
        for (var settlement : settlements.values()) {
            if (settlement.admitted == null) continue;
            settlement.admitted.forEach((order, commitment) -> {
                var player = session.findPlayer(commitment.request().victim());
                if (player != null && player.alive()) pending.put(order, commitment);
            });
        }
        return List.copyOf(pending.values());
    }
    public void clear() {
        settlements.values().forEach(Settlement::cancel);
        settlements.clear();
        commitments.clear();
        orderById.clear();
        deathsByPhase.clear();
        nextOrdinals.clear();
        currentSegment = null;
        current = null;
        terminalObservationsDelivered = false;
    }
}
