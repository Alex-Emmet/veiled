package net.methanium.veiled.game.action;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Comparator;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;

public final class NightResolver {
    public record DeferredActionResolved(UUID actor, String abilityId, net.methanium.veiled.game.ability.AbilityTarget target,
            int selectedRound, int resolveRound) {}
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
            == net.methanium.veiled.game.ability.ResolutionTiming.NIGHT_END).toList());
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
        List<AbilityResolution> results = new ArrayList<>();
        executor.beginStage();
        try {
            for (int selectedRound : resolutionRounds) results.addAll(resolveStepSnapshot(step, selectedRound));
        } finally {
            executor.endStage();
        }
        stepIndex++;
        session.applyAbilityResolutions(results,
            step == ResolutionStep.PROTECTION_AND_LETHAL ? DeathCause.NIGHT_KILL : DeathCause.ABILITY);
        if (step == ResolutionStep.INFORMATION) {
            var hostageOrders = net.methanium.veiled.game.core.CoreProposedCommitments.endNightHostageOrders(session);
            if (!hostageOrders.isEmpty()) {
                session.applyAbilityResolutions(hostageOrders, DeathCause.ABILITY);
                state = NightResolutionState.DEATH_EFFECTS;
                return;
            }
        }
        if (step == ResolutionStep.PROTECTION_AND_LETHAL) {
            session.schedule().settleDeaths(net.methanium.veiled.game.schedule.PhaseOccurrence.lethal(session.round()));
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
        resolveTerminalInformation();
        complete = true;
        state = NightResolutionState.COMPLETE;
        return true;
    }

    private void resolveTerminalInformation() {
        if (terminalInformationResolved) return;
        terminalInformationResolved = true;
        var results = new ArrayList<AbilityResolution>();
        for (int selectedRound : resolutionRounds) {
            results.addAll(resolveStepSnapshot(ResolutionStep.INFORMATION, selectedRound));
        }
        var safe = results.stream().filter(result -> result.successful()
            && result.effects().hasOnlyObservations()).toList();
        for (var result : results) {
            if (safe.contains(result)) continue;
            session.ledger().actionResolution(session.factContext(), new net.methanium.veiled.game.history.ActionResolutionRecord(
                result.executionId(), result.intent().actorId(), result.selectedAbilityInstanceId(), result.selectedAbilityId(),
                result.selectedRound() == null ? session.round() : result.selectedRound(),
                result.selectedPhase() == null ? session.phase() : result.selectedPhase(),
                result.effects().invalidated() ? net.methanium.veiled.game.history.ActionResolutionStatus.INVALIDATED
                    : result.successful() ? net.methanium.veiled.game.history.ActionResolutionStatus.CANCELLED_AT_MATCH_END
                    : net.methanium.veiled.game.history.ActionResolutionStatus.NO_EFFECT, List.of()));
        }
        if (!safe.isEmpty()) {
            session.applyAbilityResolutions(safe, DeathCause.ABILITY);
        }
        session.schedule().deliverTerminalObservations(session.round());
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

    private List<AbilityResolution> resolveStepSnapshot(ResolutionStep step, int selectedRound) {
        List<AbilityResolution> results = new ArrayList<>();
        for (LockedNightAction action : lockedActions) {
            if (action.selectedRound() != selectedRound) continue;
            GamePlayer actor = session.player(action.actor());
            AbilityInstance ability = action.ability();
            AbilityDefinition definition = ability.definition();
            if (definition.resolutionStep() != step) continue;
            if (!session.nightDeferrals().valid(action)
                    || !actor.alive() && definition.pendingDeathPolicy() == PendingActionDeathPolicy.CANCEL_ON_DEATH) {
                recordUnexecuted(action, net.methanium.veiled.game.history.ActionResolutionStatus.INVALIDATED);
                continue;
            }
            if (!mergedNight && action.selectedRound() == session.round()) results.add(executor.executeLocked(action));
            else {
                var resolved = executor.executeLocked(action);
                resolved.effects().causalFact(new DeferredActionResolved(action.actor(), action.ability().definition().id(),
                    action.intent().target(), action.selectedRound(), session.round()));
                results.add(resolved);
            }
        }
        if (!mergedNight && selectedRound == session.round())
            results.addAll(session.events().dispatchAutomatic(new GameEvent.NightStep(session.round(), step),
                ability -> ability.definition().resolutionStep() == step));
        return results;
    }

    public void recordUnexecuted(LockedNightAction action, net.methanium.veiled.game.history.ActionResolutionStatus status) {
        session.ledger().actionResolution(session.factContext(), new net.methanium.veiled.game.history.ActionResolutionRecord(
            action.executionId(), action.actor(), action.ability().instanceId(), action.ability().definition().id(),
            action.selectedRound(), net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION, status, List.of()));
    }

    public void recordTerminalCancellations() {
        for (var action : lockedActions) recordUnexecuted(action, net.methanium.veiled.game.history.ActionResolutionStatus.CANCELLED_AT_MATCH_END);
        for (var action : session.nightDeferrals().pending()) recordUnexecuted(action, net.methanium.veiled.game.history.ActionResolutionStatus.CANCELLED_AT_MATCH_END);
    }

}
