package net.methanium.veiled.game.mechanics.resolution;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.mechanics.choice.CascadeId;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.event.AutomaticDispatchCursor;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.action.ActionInterruption;

public final class RuleResolutionCoordinator {
    private final GameSession session;
    private boolean abandoned;
    private final ResolutionLimits limits;
    private final ResolutionObserver observer;
    private final long nanosPerTick;
    private final java.util.function.LongSupplier clock;
    private long timedTick = Long.MIN_VALUE;
    private long elapsedThisTick;
    private long sliceStarted;
    private boolean timing;
    private long observedCandidates;
    private final Deque<List<GameEvent>> eventBatches = new ArrayDeque<>();
    private enum ApplicationMode { GAMEPLAY, TERMINAL_INFORMATION }

    private record PendingEffects(List<AbilityResolution> results, DeathCause cause, ApplicationMode mode) {}
    private final Deque<PendingEffects> pendingEffects = new ArrayDeque<>();
    private record Application(List<AbilityResolution> results,
            ExactWork<net.methanium.veiled.game.mechanics.action.resolution.EffectApplicationResult> work,
            Runnable committed, ApplicationMode mode) {}
    private Application application;
    private record PendingEvaluation(ExactWork<?> work, Runnable completed) {}
    private final Deque<PendingEvaluation> pendingEvaluations = new ArrayDeque<>();
    private final Deque<Runnable> terminalCleanup = new ArrayDeque<>();
    private Long cleanupTick;

    public void enqueueResolutions(List<AbilityResolution> results, DeathCause cause) {
        if (abandoned || results.isEmpty() || status == ResolutionStatus.FAILED) return;
        var context = session.factContext();
        for (var result : results) session.actionExecutions().evaluated(result, context);
        pendingEffects.addLast(new PendingEffects(List.copyOf(results), cause, ApplicationMode.GAMEPLAY));
        unsettled();
    }
    public void cancelPendingResolutions() {
        abandoned = true;
        eventBatches.clear();
        pendingEffects.clear();
        promptCandidates.clear();
        cancelApplication();
        cancelEvaluations();
        cancelCursor();
        promptCursor = null;
        external = null;
        session.choices().synchronizeInputDeadlines(session.currentTick());
    }

    public void requestSettlement() { if (!abandoned && status != ResolutionStatus.FAILED) unsettled(); }
    public void enqueueChoiceEvaluation(ExactWork<List<AbilityResolution>> work, Runnable committed) {
        enqueueWork(work, results -> beginApplication(results, DeathCause.ABILITY, committed));
    }

    public <T> void enqueueWork(ExactWork<T> work, Consumer<T> completed) {
        enqueueWork(work, completed, true);
    }

    public void enqueueBoundaryWork(ExactWork<Void> work) {
        enqueueWork(work, ignored -> {}, false);
    }

    private <T> void enqueueWork(ExactWork<T> work, Consumer<T> completed, boolean notify) {
        if (abandoned || status == ResolutionStatus.FAILED) {
            work.cancel();
            return;
        }
        pendingEvaluations.addLast(new PendingEvaluation(work, () -> completed.accept(work.completedValue())));
        unsettled(notify);
        session.choices().synchronizeInputDeadlines(session.currentTick());
    }

    // Dispatches only the filtered automatic abilities through the evaluation queue and this tick's candidate allowance.
    public void enqueueAutomaticEvaluation(List<GameEvent> events,
            java.util.function.Predicate<net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance> filter) {
        if (abandoned || events.isEmpty() || status == ResolutionStatus.FAILED) return;
        var capturedEvents = List.copyOf(events);
        unsettled();
        if (capturedEvents.size() > limits.maxEventsPerCascade() - cascadeEvents) {
            fail(ResolutionObserver.FailureKind.EVENT_LIMIT_EXCEEDED, "EVENT_LIMIT_EXCEEDED:" + capturedEvents.getFirst(), null);
            return;
        }
        cascadeEvents += capturedEvents.size();
        var dispatch = session.events().automaticCursor(capturedEvents, filter, false);
        ExactWork<List<AbilityResolution>> work = new ExactWork<>() {
            private boolean complete;

            @Override
            public boolean advance(ResolutionWorkBudget budget) {
                while (dispatch.hasNext()) {
                    if (!dispatch.evaluating() && !claimCandidate(budgetTick, dispatch.position())) return false;
                    if (!dispatch.advance(budget)) return false;
                }
                complete = true;
                return true;
            }

            @Override
            public List<AbilityResolution> completedValue() {
                if (!complete) throw new IllegalStateException("Automatic evaluation is incomplete");
                return dispatch.completedResults();
            }

            @Override
            public void cancel() {
                dispatch.cancel();
            }
        };
        enqueueChoiceEvaluation(work, () -> {});
    }
    public void abandonForGameEnd() {
        session.actionExecutions().terminate(ActionInterruption.Cause.MATCH_ENDED, null);
        session.nightContinuations().clear();
        session.nightResponses().clear();
        cancelPendingResolutions();
        status = ResolutionStatus.STABLE;
        failure = null;
        settled = true;
    }
    private final List<GameEvent> promptCandidates = new java.util.ArrayList<>();
    private AutomaticDispatchCursor cursor;
    private net.methanium.veiled.game.mechanics.event.PromptDiscoveryCursor promptCursor;
    public static final class ExternalEvaluation {
        private final ApplicationMode mode;

        private ExternalEvaluation(ApplicationMode mode) { this.mode = mode; }
    }
    private ExternalEvaluation external;
    public boolean evaluating() {
        return external != null || promptCursor != null || application != null || !pendingEvaluations.isEmpty()
            || session.nightContinuations().preparingPrompts() || cursor != null && cursor.evaluating();
    }
    public void requirePromptInput() {
        if (status == ResolutionStatus.FAILED)
            throw new GameRuleException("RESOLUTION_FAILED");
        if (evaluating()) throw new GameRuleException("RESOLUTION_PENDING");
        if (!acceptsPromptInput()) throw new GameRuleException("NIGHT_CHOICES_LOCKED");
    }

    public boolean acceptsPromptInput() {
        return !abandoned && status != ResolutionStatus.FAILED && !evaluating();
    }

    public ExternalEvaluation beginExternalEvaluation() {
        return beginExternalEvaluation(ApplicationMode.GAMEPLAY);
    }

    public ExternalEvaluation beginTerminalEvaluation() {
        if (session.outcome() == null) throw new IllegalStateException("Terminal evaluation requires a fixed outcome");
        return beginExternalEvaluation(ApplicationMode.TERMINAL_INFORMATION);
    }

    private ExternalEvaluation beginExternalEvaluation(ApplicationMode mode) {
        if (!stable() || abandoned) throw new IllegalStateException("Resolution is unsettled");
        external = new ExternalEvaluation(mode);
        unsettled(mode == ApplicationMode.GAMEPLAY);
        session.choices().synchronizeInputDeadlines(session.currentTick());
        return external;
    }
    public boolean owns(ExternalEvaluation token) {
        return token != null && external == token && !abandoned && status != ResolutionStatus.FAILED;
    }
    public boolean claimExternalCandidate(ExternalEvaluation token, long tick, String position) {
        if (!owns(token)) return false;
        return claimCandidate(tick, position);
    }
    public <T> T observeExternalEvaluation(ExternalEvaluation token, java.util.function.Supplier<T> evaluation) {
        if (!owns(token)) throw new IllegalStateException("Stale evaluation");
        long started = beginTiming(session.currentTick()), before = observedCandidates;
        try { return evaluation.get(); }
        finally {
            long duration = finishTiming(started);
            try { observer.observed(new ResolutionObserver.Observation(status, duration,
                observedCandidates - before, cascadeCandidates, cascadeEvents, eventBatches.size(), pendingEffects.size(), promptCandidates.size(),
                nanosPerTick > 0 && elapsedThisTick - duration <= nanosPerTick && elapsedThisTick > nanosPerTick)); }
            catch (RuntimeException | LinkageError ignored) { }
        }
    }
    public void commitExternalEvaluation(ExternalEvaluation token, List<AbilityResolution> results, DeathCause cause) {
        commitExternalEvaluation(token, results, cause, ApplicationMode.GAMEPLAY);
    }

    public void commitTerminalInformation(ExternalEvaluation token, List<AbilityResolution> results) {
        if (session.outcome() == null) throw new IllegalStateException("Terminal application requires a fixed outcome");
        commitExternalEvaluation(token, results, DeathCause.ABILITY, ApplicationMode.TERMINAL_INFORMATION);
    }

    private void commitExternalEvaluation(ExternalEvaluation token, List<AbilityResolution> results, DeathCause cause,
            ApplicationMode mode) {
        if (!owns(token) || token.mode != mode) throw new IllegalStateException("Wrong external evaluation");
        session.views().mutate(() -> {
            try {
                pendingEffects.addLast(new PendingEffects(List.copyOf(results), cause, mode));
                external = null;
                status = ResolutionStatus.RUNNING;
                pump();
            } finally {
                session.choices().synchronizeInputDeadlines(session.currentTick());
            }
        });
    }

    public void cancelExternalEvaluation(ExternalEvaluation token) {
        if (external != token) return;
        session.views().mutate(() -> {
            external = null;
            session.choices().synchronizeInputDeadlines(session.currentTick());
        });
    }

    private boolean claimCandidate(long tick, String position) {
        if (abandoned || status == ResolutionStatus.FAILED) return false;
        if (budgetTick != tick) { budgetTick = tick; candidatesThisTick = 0; }
        if (cascadeCandidates >= limits.maxCandidatesPerCascade()) { fail(ResolutionObserver.FailureKind.CANDIDATE_LIMIT_EXCEEDED, "CANDIDATE_LIMIT_EXCEEDED:" + position, null); return false; }
        if (candidatesThisTick >= limits.maxCandidatesPerTick() || timeSpent()) { status = ResolutionStatus.DEFERRED; return false; }
        candidatesThisTick++; cascadeCandidates++; observedCandidates++;
        lastCandidate = position; status = ResolutionStatus.RUNNING; return true;
    }
    private boolean pumping;
    private boolean driving;
    private boolean notifying;
    private boolean settled = true;
    private boolean notifyOnSettlement;
    private CascadeId cascade = new CascadeId(UUID.randomUUID());

    public CascadeId cascade() { return cascade; }
    private long budgetTick = Long.MIN_VALUE;
    private long candidatesThisTick;
    private long cascadeCandidates;
    private long workTick = Long.MIN_VALUE;
    private ResolutionWorkBudget workBudget;
    private long cascadeWork;
    private long cascadeEvents;
    private ResolutionStatus status = ResolutionStatus.STABLE;
    private String failure;
    private java.util.UUID incidentId;
    private PublicResolutionProgress publishedProgress = PublicResolutionProgress.READY;
    private String lastCandidate = "none";
    private net.methanium.veiled.game.session.state.MatchPhase logicalPhase;
    public net.methanium.veiled.game.session.state.MatchPhase logicalPhase() { return logicalPhase == null ? session.phase() : logicalPhase; }
    public void carryLogicalPhase(net.methanium.veiled.game.session.state.MatchPhase phase) { logicalPhase = phase; }

    public RuleResolutionCoordinator(GameSession session) { this(session, ResolutionLimits.configured()); }

    public RuleResolutionCoordinator(GameSession session, ResolutionLimits limits) {
        this(session, limits, session.host().resolutionObserver(session.matchId().value()));
    }

    public RuleResolutionCoordinator(GameSession session, ResolutionLimits limits, ResolutionObserver observer) {
        this(session, limits, observer, session.host().resolutionNanosPerTick(), System::nanoTime);
    }

    public RuleResolutionCoordinator(GameSession session, ResolutionLimits limits, ResolutionObserver observer,
            long nanosPerTick, java.util.function.LongSupplier clock) {
        this.session = session;
        this.limits = limits;
        this.observer = java.util.Objects.requireNonNull(observer);
        if (nanosPerTick < 0) throw new IllegalArgumentException("Negative resolution time allowance");
        this.nanosPerTick = nanosPerTick;
        this.clock = java.util.Objects.requireNonNull(clock);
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

    private void unsettled() { unsettled(true); }

    private void unsettled(boolean notify) {
        if (settled) {
            notifyOnSettlement = false;
            cascade = new CascadeId(UUID.randomUUID());
            if (!driving) {
                cascadeCandidates = 0;
                cascadeEvents = 0;
                cascadeWork = 0;
            }
            settled = false;
        }
        notifyOnSettlement |= notify;
        status = ResolutionStatus.RUNNING;
    }

    public boolean blocked() {
        return status == ResolutionStatus.FAILED || session.prompts().hasPending()
            || status == ResolutionStatus.WAITING_FOR_PROMPT && session.choices().hasDueCascadeInput(cascade);
    }

    public boolean stable() {
        return status != ResolutionStatus.FAILED && !pumping && cursor == null && eventBatches.isEmpty()
            && promptCursor == null && external == null && promptCandidates.isEmpty() && pendingEffects.isEmpty()
            && application == null && pendingEvaluations.isEmpty() && !session.nightContinuations().preparingPrompts()
            && !session.prompts().hasPending() && !session.execution().hasPending()
            && (abandoned || !session.choices().hasUnsettledDueEffects(cascade));
    }

    public PublicResolutionProgress publicProgress() {
        if (incidentId != null) return new PublicResolutionProgress(PublicResolutionProgress.State.FAILED, incidentId);
        return stable() && settled && !notifying ? PublicResolutionProgress.READY : PublicResolutionProgress.PROCESSING;
    }

    public void publishProgress() {
        var current = publicProgress();
        if (current.equals(publishedProgress)) return;
        publishedProgress = current;
        session.views().publishAll();
    }

    public ResolutionWorkBudget workBudgetForTick(long tick) {
        if (workBudget == null || workTick != tick) {
            workTick = tick;
            workBudget = new ResolutionWorkBudget(limits.maxOperationsPerTick(), this::chargeWork);
        }
        return workBudget;
    }

    private boolean chargeWork() {
        if (status == ResolutionStatus.FAILED || timeSpent()) return false;
        if (cascadeWork >= limits.maxOperationsPerCascade()) {
            fail(ResolutionObserver.FailureKind.WORK_LIMIT_EXCEEDED, "WORK_LIMIT_EXCEEDED", null);
            return false;
        }
        cascadeWork++;
        return true;
    }

    private long beginTiming(long tick) {
        if (timedTick != tick) {
            timedTick = tick;
            elapsedThisTick = 0;
        }
        timing = true;
        sliceStarted = clock.getAsLong();
        return sliceStarted;
    }

    private long finishTiming(long started) {
        long duration = clock.getAsLong() - started;
        elapsedThisTick += duration;
        timing = false;
        return duration;
    }

    private boolean timeSpent() {
        return nanosPerTick > 0 && timing && clock.getAsLong() - sliceStarted >= nanosPerTick - elapsedThisTick;
    }

    public void pump() { pumpForTick(session.currentTick()); }

    public void pumpForTick(long tick) {
        session.host().requireOwnerThread();
        session.choices().synchronizeInputDeadlines(tick);
        if (abandoned || external != null || driving || pumping || notifying || blocked()) return;
        driving = true;
        try {
            session.views().mutate(() -> {
                try {
                    do {
                        pumpSlice(tick);
                    } while (!blocked() && status == ResolutionStatus.RUNNING);
                } finally {
                    session.choices().synchronizeInputDeadlines(tick);
                    publishProgress();
                }
            });
        } finally {
            driving = false;
        }
    }

    private void pumpSlice(long tick) {
        long observedStart = beginTiming(tick), candidatesBefore = observedCandidates;
        if (budgetTick != tick) {
            budgetTick = tick;
            candidatesThisTick = 0;
        }
        pumping = true;
        try {
            while (!abandoned && status != ResolutionStatus.FAILED) {
                if (application != null) {
                    boolean terminal = application.mode() == ApplicationMode.TERMINAL_INFORMATION;
                    if (!advanceApplication(tick)) return;
                    if (terminal) {
                        settle();
                        break;
                    }
                    continue;
                }
                if (!pendingEvaluations.isEmpty()) {
                    var pending = pendingEvaluations.getFirst();
                    if (!pending.work().advance(workBudgetForTick(tick))) {
                        if (status != ResolutionStatus.FAILED) status = ResolutionStatus.DEFERRED;
                        return;
                    }
                    pendingEvaluations.removeFirst();
                    pending.completed().run();
                    continue;
                }
                if (cursor == null && !eventBatches.isEmpty()) {
                    List<GameEvent> events = eventBatches.removeFirst();
                    promptCandidates.addAll(events);
                    cursor = session.events().automaticCursor(events);
                }
                if (cursor != null) {
                    while (status != ResolutionStatus.FAILED && cursor.hasNext()) {
                        if (!cursor.evaluating() && !claimCandidate(tick, lastCandidate)) return;
                        if (!cursor.advance(workBudgetForTick(tick))) {
                            if (status != ResolutionStatus.FAILED) status = ResolutionStatus.DEFERRED;
                            return;
                        }
                        if (abandoned) return;
                        lastCandidate = cursor.position();
                    }
                    if (status == ResolutionStatus.FAILED) return;
                    var results = cursor.completedResults();
                    cursor = null;
                    beginApplication(results, DeathCause.ABILITY, () -> {});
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
                    var prompts = promptCursor.completedPrompts();
                    promptCursor = null;
                    if (!prompts.isEmpty()) {
                        ResolutionInputOpening.open(session, cascade, tick, prompts);
                        waitForInput();
                        return;
                    }
                }
                if (session.execution().hasPending()) {
                    unsettled();
                    enqueueBatch(session.execution().drainResolved());
                    continue;
                }
                if (!pendingEffects.isEmpty()) {
                    var pending = pendingEffects.removeFirst();
                    beginApplication(pending.results(), pending.cause(), () -> {}, pending.mode());
                    continue;
                }
                var choices = session.choices();
                if (choices.drain(new net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor(session), cascade)) continue;
                if (ResolutionInputOpening.open(session, cascade, tick, List.of())) {
                    waitForInput();
                    return;
                }
                if (choices.hasUnsettledDueEffects(cascade))
                    throw new IllegalStateException("Due choices have unresolved dependencies");
                var continuations = session.nightContinuations().advancePromptBatch(workBudgetForTick(tick));
                if (continuations == null) {
                    if (status != ResolutionStatus.FAILED) status = ResolutionStatus.DEFERRED;
                    return;
                }
                if (!continuations.isEmpty()) {
                    ResolutionInputOpening.open(session, cascade, tick, continuations);
                    waitForInput();
                    return;
                }
                settle();
                break;
            }
        } catch (RuntimeException exception) {
            if (status != ResolutionStatus.FAILED) fail(ResolutionObserver.FailureKind.DISPATCH_FAILED, "DISPATCH_FAILED:" + (cursor == null ? "effects" : cursor.position()) + ":" + exception, exception);
        } finally {
            pumping = false;
            long duration = finishTiming(observedStart);
            try { observer.observed(new ResolutionObserver.Observation(status, duration,
                observedCandidates - candidatesBefore, cascadeCandidates, cascadeEvents, eventBatches.size(), pendingEffects.size(), promptCandidates.size(),
                nanosPerTick > 0 && elapsedThisTick - duration <= nanosPerTick && elapsedThisTick > nanosPerTick)); }
            catch (RuntimeException | LinkageError ignored) { }
        }
        if (stable() && !settled) {
            settled = true;
            if (notifyOnSettlement) {
                notifying = true;
                try {
                    session.onResolutionStable();
                } finally {
                    notifying = false;
                }
            }
        }
    }

    private void settle() {
        status = ResolutionStatus.STABLE;
        logicalPhase = null;
    }

    private void waitForInput() {
        status = ResolutionStatus.WAITING_FOR_PROMPT;
        session.views().publishAll();
    }

    public void failAdministrativeMutation(RuntimeException failure) { fail(ResolutionObserver.FailureKind.ADMIN_MUTATION_FAILED, "ADMIN_MUTATION_FAILED", failure); }

    public void failEvaluation(RuntimeException failure) {
        fail(ResolutionObserver.FailureKind.EVALUATION_FAILED, "EVALUATION_FAILED", failure);
    }

    private void fail(ResolutionObserver.FailureKind kind, String reason, Throwable cause) {
        if (status == ResolutionStatus.FAILED) return;
        status = ResolutionStatus.FAILED;
        failure = reason;
        incidentId = java.util.UUID.randomUUID();
        session.actionExecutions().terminate(ActionInterruption.Cause.RESOLUTION_FAILED, incidentId);
        cancelCursor();
        external = null;
        cancelApplication();
        cancelEvaluations();
        try {
            observer.failed(new ResolutionObserver.Failure(kind, cascadeCandidates, cascadeEvents,
                eventBatches.size(), pendingEffects.size(), promptCandidates.size(), cause));
        }
        catch (RuntimeException | LinkageError ignored) { }
        session.choices().failed(reason);
        session.choices().synchronizeInputDeadlines(session.currentTick());
        session.audit("resolution_failed", incidentId + ":" + reason + ":events=" + cascadeEvents + ":candidates=" + cascadeCandidates);
        System.getLogger(RuleResolutionCoordinator.class.getName()).log(System.Logger.Level.ERROR,
            "Match " + session.matchId() + " rule resolution failed, incident " + incidentId + ": " + failure);
        publishProgress();
    }

    public void completePromptLayer(List<AbilityResolution> prompted) {
        completePromptEvaluation(ExactWork.completed(prompted));
    }

    public void completePromptEvaluation(ExactWork<List<AbilityResolution>> prompted) {
        if (abandoned || status == ResolutionStatus.FAILED) return;
        session.views().mutate(() -> {
            enqueueChoiceEvaluation(prompted, () -> {});
            pump();
        });
    }

    private void cancelEvaluations() {
        while (!pendingEvaluations.isEmpty()) cancelTerminalWork(pendingEvaluations.removeFirst().work()::cancel);
    }

    private void cancelApplication() {
        var pending = application;
        application = null;
        if (pending != null) cancelTerminalWork(pending.work()::cancel);
    }

    private void cancelCursor() {
        var pending = cursor;
        cursor = null;
        if (pending != null) cancelTerminalWork(pending::cancel);
    }

    public void cancelTerminalWork(Runnable cancel) {
        try {
            cancel.run();
        } catch (RuntimeException failure) {
            terminalCleanup.addLast(cancel);
            session.audit("resolution_cleanup_failed", failure.toString());
        }
    }

    public boolean terminalCleanupSettled() { return terminalCleanup.isEmpty(); }

    public void advanceTerminalCleanup(long tick) {
        if (terminalCleanup.isEmpty() || java.util.Objects.equals(cleanupTick, tick)) return;
        cleanupTick = tick;
        retryTerminalCleanup(() -> true);
    }

    public void retryTerminalCleanup(java.util.function.BooleanSupplier mayStart) {
        int attempts = Math.min(16, terminalCleanup.size());
        while (attempts-- > 0 && mayStart.getAsBoolean()) {
            var cancel = terminalCleanup.removeFirst();
            try { cancel.run(); }
            catch (RuntimeException failure) { terminalCleanup.addLast(cancel); }
        }
    }

    private void beginApplication(List<AbilityResolution> results, DeathCause cause, Runnable committed) {
        beginApplication(results, cause, committed, ApplicationMode.GAMEPLAY);
    }

    private void beginApplication(List<AbilityResolution> results, DeathCause cause, Runnable committed, ApplicationMode mode) {
        var work = mode == ApplicationMode.TERMINAL_INFORMATION ? session.effects().beginTerminalInformation(results)
            : session.effects().beginApplication(results, cause);
        application = new Application(results, work, committed, mode);
    }

    private boolean advanceApplication(long tick) {
        var pending = application;
        try {
            if (!pending.work().advance(workBudgetForTick(tick))) {
                if (status != ResolutionStatus.FAILED) status = ResolutionStatus.DEFERRED;
                return false;
            }
            application = null;
            enqueueBatch(pending.work().completedValue().producedEvents());
            pending.committed().run();
            return true;
        } catch (RuntimeException exception) {
            fail(ResolutionObserver.FailureKind.EFFECT_APPLICATION_FAILED, "EFFECT_APPLICATION_FAILED:"
                + pending.results().stream().map(result -> result.executionId().toString()).toList(), exception);
            throw exception;
        }
    }

}
