package net.methanium.veiled.game.mechanics.action.resolution;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.night.NightResolutionState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Comparator;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class NightResolver {
    public record DeferredActionResolved(UUID actor, String abilityId, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target,
            int selectedRound, int resolveRound) implements net.methanium.veiled.game.history.HistoryFact {}
    private final GameSession session;
    private final AbilityExecutor executor;
    private List<LockedNightAction> lockedActions = List.of();
    private boolean mergedNight;
    private List<Integer> resolutionRounds = List.of();
    private int stepIndex;
    private boolean started;
    private boolean complete;
    private boolean terminalInformationResolved;
    private NightResolutionState state = NightResolutionState.IDLE;

    private StepCursor pending;
    private Runnable afterSettlement;
    private final class StepCursor {
        final ResolutionStep step;
        final boolean terminal;
        final List<LockedNightAction> locked = lockedActions;
        final List<Integer> rounds = resolutionRounds;
        final List<AbilityResolution> results = new ArrayList<>();
        final AbilityExecutor.EvaluationStage stage;
        final net.methanium.veiled.game.mechanics.resolution.RuleResolutionCoordinator.ExternalEvaluation token;
        int roundIndex, lockedIndex;
        net.methanium.veiled.game.mechanics.event.AutomaticDispatchCursor automatic;
        net.methanium.veiled.game.mechanics.resolution.ExactWork<AbilityResolution> evaluation;
        StepCursor(ResolutionStep step, boolean terminal) {
            this.step = step; this.terminal = terminal;
            stage = terminal ? null : executor.newEvaluationStage();
            token = session.resolution().beginExternalEvaluation();
        }
        boolean slice(long tick) {
            var budget = session.resolution().workBudgetForTick(tick);
            while (roundIndex < rounds.size()) {
                int selectedRound = rounds.get(roundIndex);
                while (lockedIndex < locked.size()) {
                    var action = locked.get(lockedIndex);
                    if (evaluation == null) {
                        if (!session.resolution().claimExternalCandidate(token, tick, "night:" + step + ":" + action.executionId())) return false;
                        if (action.selectedRound() != selectedRound || action.ability().definition().resolutionStep() != step) {
                            lockedIndex++;
                            continue;
                        }
                        var actor = session.player(action.actor());
                        if (!session.nightDeferrals().valid(action) || !actor.alive()
                                && action.ability().definition().pendingDeathPolicy() == PendingActionDeathPolicy.CANCEL_ON_DEATH) {
                            recordUnexecuted(action, net.methanium.veiled.game.history.action.ActionResolutionStatus.INVALIDATED);
                            lockedIndex++;
                            continue;
                        }
                        evaluation = executor.beginLocked(action);
                    }
                    if (!evaluation.advance(budget)) return false;
                    var resolved = evaluation.completedValue();
                    evaluation = null;
                    lockedIndex++;
                    if (mergedNight || action.selectedRound() != session.round())
                        resolved.effects().causalFact(new DeferredActionResolved(action.actor(), action.ability().definition().id(),
                            action.intent().target(), action.selectedRound(), session.round()));
                    results.add(resolved);
                }
                if (!mergedNight && selectedRound == session.round()) {
                    if (automatic == null) automatic = session.events().automaticCursor(
                        List.of(new GameEvent.NightStep(session.round(), step)), ability -> ability.definition().resolutionStep() == step, false);
                    while (automatic.hasNext()) {
                        if (!automatic.evaluating() && !session.resolution().claimExternalCandidate(token, tick, "night automatic:" + step)) return false;
                        if (!automatic.advance(budget)) return false;
                    }
                    results.addAll(automatic.completedResults()); automatic = null;
                }
                roundIndex++; lockedIndex = 0;
            }
            return true;
        }

        void cancel() {
            if (evaluation != null) evaluation.cancel();
            if (automatic != null) automatic.cancel();
        }
    }

    public void resumePendingEvaluation(long tick) {
        if (afterSettlement != null && session.resolution().stable()) {
            var completeStep = afterSettlement;
            afterSettlement = null;
            completeStep.run();
        }
        var work = pending;
        if (work == null) return;
        if (!session.resolution().owns(work.token)) {
            work.cancel();
            pending = null;
            return;
        }
        try {
            boolean done = session.resolution().observeExternalEvaluation(work.token,
                () -> work.stage == null ? work.slice(tick) : executor.inStage(work.stage, () -> work.slice(tick)));
            if (!done) return;
            pending = null;
            if (work.terminal) { finishTerminalInformation(work); return; }
            stepIndex++;
            afterSettlement = () -> finishStep(work.step);
            session.resolution().commitExternalEvaluation(work.token, work.results,
                work.step == ResolutionStep.PROTECTION_AND_LETHAL ? DeathCause.NIGHT_KILL : DeathCause.ABILITY);
            if (session.resolution().stable()) {
                afterSettlement = null;
                finishStep(work.step);
            }
        } catch (RuntimeException failure) {
            work.cancel();
            pending = null;
            session.resolution().failEvaluation(failure);
            throw failure;
        }
    }

    private static final List<ResolutionStep> STEPS = List.of(
        ResolutionStep.INFORMATION_MODIFIERS,
        ResolutionStep.CONTROL,
        ResolutionStep.PROTECTION_AND_LETHAL,
        ResolutionStep.POST_LETHAL,
        ResolutionStep.NIGHT_END,
        ResolutionStep.INFORMATION
    );

    public NightResolver(GameSession session, AbilityExecutor executor, EffectResolver effects) {
        this.session = session;
        this.executor = executor;
    }

    public void resolve(Map<UUID, AbilityIntent> intents) {
        begin(intents);
        while (!complete && !session.prompts().hasPending()) {
            int previousStep = stepIndex;
            NightResolutionState previousState = state;
            tick(session.currentTick());
            if (!complete && !session.prompts().hasPending()
                    && previousStep == stepIndex && previousState == state) break;
        }
    }

    public void begin(Map<UUID, AbilityIntent> intents) {
        begin(intents.values().stream().map(session.actions()::captured).toList());
    }

    public void begin(List<LockedNightAction> selected) {
        if (started) throw new IllegalStateException("Night resolver already started");
        if (session.nightDeferrals().active()) {
            session.nightDeferrals().hold(selected, executor);
            started = true;
            complete = true;
            state = NightResolutionState.COMPLETE;
            return;
        }
        mergedNight = session.nightDeferrals().receivingDeferredNight();
        var combined = new ArrayList<>(session.nightDeferrals().takeDue());
        combined.addAll(selected.stream().filter(action -> action.ability().definition().resolutionTiming()
            == net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming.NIGHT_END).toList());
        if (mergedNight) combined.addAll(session.nightDeferrals().automaticActions(executor));
        lockedActions = combined.stream().sorted(Comparator.comparingInt(LockedNightAction::selectedRound)
            .thenComparingInt(action -> session.player(action.actor()).seatIndex())
            .thenComparing(action -> action.ability().definition().id()).thenComparingLong(LockedNightAction::selectionSequence)).toList();
        resolutionRounds = java.util.stream.Stream.concat(lockedActions.stream().map(LockedNightAction::selectedRound),
            java.util.stream.Stream.of(session.round())).distinct().sorted().toList();
        stepIndex = 0;
        started = true;
        complete = false;
        state = NightResolutionState.INFORMATION_MODIFIERS;
    }

    public void tick(long currentTick) {
        if (!started || complete) return;
        if (pending != null) { resumePendingEvaluation(currentTick); return; }
        if (afterSettlement != null) { resumePendingEvaluation(currentTick); return; }
        if (!session.resolution().stable()) return;
        if (state == NightResolutionState.DEATH_EFFECTS) {
            session.resolution().pump();
            if (!session.resolution().stable()) return;
            state = nextState();
        }
        if (beforeInformationBoundary()) {
            if (!session.resolution().stable()) return;
            if (finishIfTerminal()) return;
        }
        if (stepIndex >= STEPS.size()) {
            state = NightResolutionState.COMPLETE;
            complete = true;
            return;
        }
        ResolutionStep step = STEPS.get(stepIndex);
        state = stateFor(step);
        pending = new StepCursor(step, false);
        resumePendingEvaluation(currentTick);
    }

    private void finishStep(ResolutionStep step) {
        if (step == ResolutionStep.INFORMATION) {
            var hostageOrders = net.methanium.veiled.game.content.core.roles.state.HostageOrders.endNightHostageOrders(session);
            if (!hostageOrders.isEmpty()) {
                session.applyAbilityResolutions(hostageOrders, DeathCause.ABILITY);
                state = NightResolutionState.DEATH_EFFECTS;
                return;
            }
        }
        if (step == ResolutionStep.PROTECTION_AND_LETHAL) {
            session.schedule().settleDeaths(net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence.lethal(session.round()));
            state = NightResolutionState.DEATH_EFFECTS;
            return;
        }
        if (session.prompts().hasPending()) return;
        complete = stepIndex >= STEPS.size();
        if (complete) state = NightResolutionState.COMPLETE;
    }

    private boolean beforeInformationBoundary() {
        return stepIndex < STEPS.size()
            && STEPS.get(stepIndex) == ResolutionStep.INFORMATION;
    }

    private NightResolutionState nextState() {
        if (stepIndex >= STEPS.size()) return NightResolutionState.COMPLETE;
        return stateFor(STEPS.get(stepIndex));
    }

    private boolean finishIfTerminal() {
        if (session.outcome() == null && !session.checkWinConditions()) return false;
        if (!terminalInformationResolved) {
            pending = new StepCursor(ResolutionStep.INFORMATION, true);
            resumePendingEvaluation(session.currentTick());
        }
        return true;
    }

    private void finishTerminalInformation(StepCursor work) {
        var results = work.results;
        var safe = results.stream().filter(result -> result.successful()
            && result.effects().hasOnlyObservations()).toList();
        for (var result : results) {
            if (safe.contains(result)) continue;
            session.ledger().actionResolution(session.factContext(), result.history(session,
                result.effects().invalidated() ? net.methanium.veiled.game.history.action.ActionResolutionStatus.INVALIDATED
                    : result.successful() ? net.methanium.veiled.game.history.action.ActionResolutionStatus.CANCELLED_AT_MATCH_END
                    : net.methanium.veiled.game.history.action.ActionResolutionStatus.NO_EFFECT, List.of()));
        }
        afterSettlement = this::completeTerminalInformation;
        session.resolution().commitExternalEvaluation(work.token, safe, DeathCause.ABILITY);
        if (session.resolution().stable()) {
            afterSettlement = null;
            completeTerminalInformation();
        }
    }

    private void completeTerminalInformation() {
        session.schedule().deliverTerminalObservations(session.round());
        terminalInformationResolved = true;
        complete = true;
        state = NightResolutionState.COMPLETE;
    }

    private NightResolutionState stateFor(ResolutionStep step) {
        return switch (step) {
            case INFORMATION_MODIFIERS -> NightResolutionState.INFORMATION_MODIFIERS;
            case CONTROL -> NightResolutionState.CONTROL;
            case PROTECTION_AND_LETHAL -> NightResolutionState.LETHAL;
            case DEATH_EFFECTS -> NightResolutionState.DEATH_EFFECTS;
            case POST_LETHAL -> NightResolutionState.POST_LETHAL;
            case NIGHT_END -> NightResolutionState.NIGHT_END;
            case INFORMATION -> NightResolutionState.INFORMATION;
        };
    }

    public boolean started() { return started; }
    public boolean future(ResolutionStep step) {
        return started && !complete && STEPS.indexOf(step) >= stepIndex;
    }

    public void enqueueContinuation(LockedNightAction action) {
        if (!future(action.ability().definition().resolutionStep()) || action.selectedRound() != session.round()
                || action.resolveRound() != session.round() || !session.nightDeferrals().valid(action)
                || session.player(action.actor()).abilities().stream().noneMatch(value -> value == action.ability())
                || lockedActions.stream().anyMatch(value -> value.ability().instanceId().equals(action.ability().instanceId())))
            throw new IllegalArgumentException("Invalid night continuation");
        var combined = new ArrayList<>(lockedActions);
        combined.add(action);
        lockedActions = combined.stream().sorted(Comparator.comparingInt(LockedNightAction::selectedRound)
            .thenComparingInt(value -> session.player(value.actor()).seatIndex())
            .thenComparing(value -> value.ability().definition().id()).thenComparingLong(LockedNightAction::selectionSequence)).toList();
    }

    public void captureAcquiredAutomatic(UUID player) {
        if (!mergedNight) return;
        for (var action : session.nightDeferrals().automaticActions(executor)) {
            if (action.actor().equals(player) && future(action.ability().definition().resolutionStep())) enqueueContinuation(action);
        }
    }
    public boolean complete() { return complete; }
    public NightResolutionState state() { return state; }
    public void reset() {
        afterSettlement = null;
        cancelPendingEvaluation();
        session.nightContinuations().clear();
        started = false;
        complete = false;
        state = NightResolutionState.IDLE;
        lockedActions = List.of();
        resolutionRounds = List.of();
        mergedNight = false;
        terminalInformationResolved = false;
        stepIndex = 0;
    }

    public void recordUnexecuted(LockedNightAction action, net.methanium.veiled.game.history.action.ActionResolutionStatus status) {
        session.ledger().actionResolution(session.factContext(), new net.methanium.veiled.game.history.action.ActionResolutionRecord(
            action.executionId(), action.actor(), action.ability().instanceId(), action.ability().definition().id(),
            action.selectedRound(), net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION, status, List.of()));
    }

    public void recordTerminalCancellations() {
        afterSettlement = null;
        if (pending != null) {
            var results = new ArrayList<>(pending.results);
            if (pending.automatic != null) results.addAll(pending.automatic.evaluatedResults());
            for (var result : results) session.ledger().actionResolution(session.factContext(),
                new net.methanium.veiled.game.history.action.ActionResolutionRecord(result.executionId(), result.intent().actorId(),
                    result.selectedAbilityInstanceId(), result.selectedAbilityId(), result.selectedRound() == null ? session.round() : result.selectedRound(),
                    result.selectedPhase() == null ? session.phase() : result.selectedPhase(),
                    net.methanium.veiled.game.history.action.ActionResolutionStatus.CANCELLED_AT_MATCH_END, List.of()));
            cancelPendingEvaluation();
        }
        for (var action : lockedActions) recordUnexecuted(action, net.methanium.veiled.game.history.action.ActionResolutionStatus.CANCELLED_AT_MATCH_END);
        for (var action : session.nightDeferrals().pending()) recordUnexecuted(action, net.methanium.veiled.game.history.action.ActionResolutionStatus.CANCELLED_AT_MATCH_END);
    }

    private void cancelPendingEvaluation() {
        if (pending == null) return;
        pending.cancel();
        session.resolution().cancelExternalEvaluation(pending.token);
        pending = null;
    }

}
