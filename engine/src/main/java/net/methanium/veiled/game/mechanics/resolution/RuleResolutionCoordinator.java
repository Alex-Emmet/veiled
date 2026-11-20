package net.methanium.veiled.game.mechanics.resolution;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.event.AutomaticDispatchCursor;
import net.methanium.veiled.game.mechanics.event.GameEvent;

public final class RuleResolutionCoordinator {
    private final GameSession session;
    private boolean abandoned;
    private final ResolutionLimits limits;
    private final ResolutionObserver observer;
    private long observedCandidates;
    private final Deque<List<GameEvent>> eventBatches = new ArrayDeque<>();
    private record PendingEffects(List<AbilityResolution> results, DeathCause cause, Runnable committed) {}
    private final Deque<PendingEffects> pendingEffects = new ArrayDeque<>();

    public void enqueueResolutions(List<AbilityResolution> results, DeathCause cause) {
        if (abandoned || results.isEmpty() || status == ResolutionStatus.FAILED) return;
        pendingEffects.addLast(new PendingEffects(List.copyOf(results), cause, () -> {}));
        unsettled();
    }
    public void cancelPendingResolutions() { pendingEffects.clear(); }
    public void requestSettlement() { if (!abandoned && status != ResolutionStatus.FAILED) unsettled(); }
    public void enqueueChoiceResolutions(List<AbilityResolution> results, Runnable committed) {
        pendingEffects.addLast(new PendingEffects(List.copyOf(results), DeathCause.ABILITY, committed));
        unsettled();
    }
    public void abandonForGameEnd() {
        session.nightContinuations().clear();
        session.nightResponses().clear();
        abandoned = true;
        eventBatches.clear();
        for (var pending : pendingEffects) for (var result : pending.results()) {
            session.ledger().actionResolution(session.factContext(), result.history(session,
                net.methanium.veiled.game.history.action.ActionResolutionStatus.CANCELLED_AT_MATCH_END, List.of()));
        }
        pendingEffects.clear();
        promptCandidates.clear();
        cursor = null; promptCursor = null; external = null;
        status = ResolutionStatus.STABLE;
        failure = null;
        settled = true;
    }
    private final List<GameEvent> promptCandidates = new java.util.ArrayList<>();
    private AutomaticDispatchCursor cursor;
    private net.methanium.veiled.game.mechanics.event.PromptDiscoveryCursor promptCursor;
    public static final class ExternalEvaluation { private ExternalEvaluation() {} }
    private ExternalEvaluation external;
    public boolean evaluating() { return external != null || promptCursor != null; }
    public ExternalEvaluation beginExternalEvaluation() {
        if (!stable() || abandoned) throw new IllegalStateException("Resolution is unsettled");
        external = new ExternalEvaluation(); unsettled(); return external;
    }
    public boolean owns(ExternalEvaluation token) { return external == token && !abandoned && status != ResolutionStatus.FAILED; }
    public boolean claimExternalCandidate(ExternalEvaluation token, long tick, String position) {
        if (!owns(token)) return false;
        return claimCandidate(tick, position);
    }
    public <T> T observeExternalEvaluation(ExternalEvaluation token, java.util.function.Supplier<T> evaluation) {
        if (!owns(token)) throw new IllegalStateException("Stale evaluation");
        long started = System.nanoTime(), before = observedCandidates;
        try { return evaluation.get(); }
        finally {
            try { observer.observed(new ResolutionObserver.Observation(status, System.nanoTime() - started,
                observedCandidates - before, cascadeCandidates, cascadeEvents, eventBatches.size(), pendingEffects.size(), promptCandidates.size())); }
            catch (RuntimeException | LinkageError ignored) { }
        }
    }
    public void commitExternalEvaluation(ExternalEvaluation token, List<AbilityResolution> results, DeathCause cause) {
        if (!owns(token)) throw new IllegalStateException("Stale evaluation");
        pendingEffects.addLast(new PendingEffects(List.copyOf(results), cause, () -> {}));
        external = null; status = ResolutionStatus.RUNNING; pump();
    }
    public void cancelExternalEvaluation(ExternalEvaluation token) { if (external == token) external = null; }

    private boolean claimCandidate(long tick, String position) {
        if (abandoned || status == ResolutionStatus.FAILED) return false;
        if (budgetTick != tick) { budgetTick = tick; candidatesThisTick = 0; }
        if (cascadeCandidates >= limits.maxCandidatesPerCascade()) { fail(ResolutionObserver.FailureKind.CANDIDATE_LIMIT_EXCEEDED, "CANDIDATE_LIMIT_EXCEEDED:" + position, null); return false; }
        if (candidatesThisTick >= limits.maxCandidatesPerTick()) { status = ResolutionStatus.DEFERRED; return false; }
        candidatesThisTick++; cascadeCandidates++; observedCandidates++;
        lastCandidate = position; status = ResolutionStatus.RUNNING; return true;
    }
    private boolean pumping;
    private boolean driving;
    private boolean notifying;
    private boolean settled = true;
    private long budgetTick = Long.MIN_VALUE;
    private long candidatesThisTick;
    private long cascadeCandidates;
    private long cascadeEvents;
    private ResolutionStatus status = ResolutionStatus.STABLE;
    private String failure;
    private String lastCandidate = "none";
    private net.methanium.veiled.game.session.state.MatchPhase logicalPhase;
    public net.methanium.veiled.game.session.state.MatchPhase logicalPhase() { return logicalPhase == null ? session.phase() : logicalPhase; }
    public void carryLogicalPhase(net.methanium.veiled.game.session.state.MatchPhase phase) { logicalPhase = phase; }

    public RuleResolutionCoordinator(GameSession session) { this(session, ResolutionLimits.configured()); }

    public RuleResolutionCoordinator(GameSession session, ResolutionLimits limits) {
        this(session, limits, session.host().resolutionObserver(session.matchId().value()));
    }

    public RuleResolutionCoordinator(GameSession session, ResolutionLimits limits, ResolutionObserver observer) {
        this.session = session;
        this.limits = limits;
        this.observer = java.util.Objects.requireNonNull(observer);
    }

    public ResolutionStatus status() { return status; }
    public String failure() { return failure; }
    public long cascadeCandidates() { return cascadeCandidates; }
    public long cascadeEvents() { return cascadeEvents; }
    public int pendingBatches() { return eventBatches.size(); }

    public void enqueueBatch(List<GameEvent> events) {
        if (abandoned || events.isEmpty() || status == ResolutionStatus.FAILED) return;
        unsettled();
        if (events.size() > limits.maxEventsPerCascade() - cascadeEvents) {
            fail(ResolutionObserver.FailureKind.EVENT_LIMIT_EXCEEDED, "EVENT_LIMIT_EXCEEDED:" + events.getFirst(), null);
            return;
        }
        cascadeEvents += events.size();
        eventBatches.addLast(List.copyOf(events));
    }

    private void unsettled() {
        if (settled) {
            if (!driving) {
                cascadeCandidates = 0;
                cascadeEvents = 0;
            }
            settled = false;
        }
        status = ResolutionStatus.RUNNING;
    }

    public boolean blocked() { return status == ResolutionStatus.FAILED || session.prompts().hasPending(); }

    public boolean stable() {
        return status != ResolutionStatus.FAILED && !pumping && cursor == null && eventBatches.isEmpty()
            && promptCursor == null && external == null && promptCandidates.isEmpty() && pendingEffects.isEmpty() && !session.prompts().hasPending() && !session.execution().hasPending();
    }

    public void pump() { pumpForTick(session.currentTick()); }

    public void pumpForTick(long tick) {
        if (abandoned || external != null || driving || pumping || notifying || blocked()) return;
        driving = true;
        try {
            session.views().mutate(() -> {
                do {
                    pumpSlice(tick);
                } while (!blocked() && status == ResolutionStatus.RUNNING);
            });
        } finally {
            driving = false;
        }
    }

    private void pumpSlice(long tick) {
        long observedStart = System.nanoTime(), candidatesBefore = observedCandidates;
        if (budgetTick != tick) {
            budgetTick = tick;
            candidatesThisTick = 0;
        }
        pumping = true;
        try {
            while (!abandoned && status != ResolutionStatus.FAILED) {
                if (cursor == null && !eventBatches.isEmpty()) {
                    List<GameEvent> events = eventBatches.removeFirst();
                    promptCandidates.addAll(events);
                    cursor = session.events().automaticCursor(events);
                }
                if (cursor != null) {
                    while (status != ResolutionStatus.FAILED && cursor.hasNext()) {
                        if (!claimCandidate(tick, lastCandidate)) return;
                        cursor.step();
                        if (abandoned) return;
                        lastCandidate = cursor.position();
                    }
                    if (status == ResolutionStatus.FAILED) return;
                    var results = cursor.completedResults();
                    cursor = null;
                    apply(results);
                    continue;
                }
                if (promptCursor == null && !promptCandidates.isEmpty()) {
                    promptCursor = session.events().promptCursor(List.copyOf(promptCandidates));
                    promptCandidates.clear();
                }
                if (promptCursor != null) {
                    while (promptCursor.hasNext()) {
                        if (!claimCandidate(tick, "prompt discovery")) return;
                        promptCursor.step();
                    }
                    var prompts = promptCursor.completedPrompts(); promptCursor = null;
                    if (!prompts.isEmpty()) {
                        session.prompts().openBatch(prompts);
                        status = ResolutionStatus.WAITING_FOR_PROMPT;
                        session.views().publishAll(); return;
                    }
                }
                if (session.execution().hasPending()) {
                    unsettled();
                    enqueueBatch(session.execution().drainResolved());
                    continue;
                }
                if (!pendingEffects.isEmpty()) {
                    var pending = pendingEffects.getFirst();
                    applyCommitted(pending.results(), pending.cause());
                    pending.committed().run();
                    pendingEffects.removeFirst();
                    continue;
                }
                if (session.choices().drain(new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(session))) continue;
                var continuations = session.nightContinuations().takeReadyPromptBatch();
                if (!continuations.isEmpty()) {
                    session.prompts().openBatch(continuations);
                    status = ResolutionStatus.WAITING_FOR_PROMPT;
                    session.views().publishAll();
                    return;
                }
                status = ResolutionStatus.STABLE;
                logicalPhase = null;
                break;
            }
        } catch (RuntimeException exception) {
            if (status != ResolutionStatus.FAILED) fail(ResolutionObserver.FailureKind.DISPATCH_FAILED, "DISPATCH_FAILED:" + (cursor == null ? "effects" : cursor.position()) + ":" + exception, exception);
        } finally {
            pumping = false;
            try { observer.observed(new ResolutionObserver.Observation(status, System.nanoTime() - observedStart,
                observedCandidates - candidatesBefore, cascadeCandidates, cascadeEvents, eventBatches.size(), pendingEffects.size(), promptCandidates.size())); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        if (stable() && !settled) {
            settled = true;
            notifying = true;
            try {
                session.onResolutionStable();
            } finally {
                notifying = false;
            }
        }
    }

    public void failAdministrativeMutation(RuntimeException failure) { fail(ResolutionObserver.FailureKind.ADMIN_MUTATION_FAILED, "ADMIN_MUTATION_FAILED", failure); }

    private void fail(ResolutionObserver.FailureKind kind, String reason, Throwable cause) {
        try {
            observer.failed(new ResolutionObserver.Failure(kind, cascadeCandidates, cascadeEvents,
                eventBatches.size(), pendingEffects.size(), promptCandidates.size(), cause));
        }
        catch (RuntimeException | LinkageError ignored) { }
        session.choices().failed(reason);
        status = ResolutionStatus.FAILED;
        failure = reason;
        session.audit("resolution_failed", reason + ":events=" + cascadeEvents + ":candidates=" + cascadeCandidates);
        System.getLogger(RuleResolutionCoordinator.class.getName()).log(System.Logger.Level.ERROR,
            "Match " + session.matchId() + " rule resolution failed: " + failure);
    }

    public void completePromptLayer(List<AbilityResolution> prompted) {
        if (abandoned || status == ResolutionStatus.FAILED) return;
        session.views().mutate(() -> {
            unsettled();
            apply(prompted);
            pump();
        });
    }

    public void apply(List<AbilityResolution> results) {
        if (abandoned || status == ResolutionStatus.FAILED) return;
        applyCommitted(results, DeathCause.ABILITY);
    }
    private void applyCommitted(List<AbilityResolution> results, DeathCause cause) {
        try {
            enqueueBatch(session.effects().apply(results, cause).producedEvents());
        } catch (RuntimeException exception) {
            fail(ResolutionObserver.FailureKind.EFFECT_APPLICATION_FAILED, "EFFECT_APPLICATION_FAILED:" + results.stream().map(result -> result.executionId().toString()).toList(), exception);
            throw exception;
        }
    }

}
