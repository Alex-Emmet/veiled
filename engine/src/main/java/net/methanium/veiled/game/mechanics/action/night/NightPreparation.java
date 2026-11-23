package net.methanium.veiled.game.mechanics.action.night;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.action.intent.LockedNightAction;
import net.methanium.veiled.game.mechanics.action.intent.NightSelection;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;

import java.util.List;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;

/** One retained transaction per night. Budget deferral never replays a completed step. */
public final class NightPreparation {
    public enum PreparationStep {
        FREEZE_INPUTS, SETTLE_DUE_CHOICES, CHECK_OUTCOME, ADMIT_ACTIONS,
        COMMIT_SELECTION_EFFECTS, RESOLVE_NIGHT_CONTROLS, START_RESOLVER, DONE
    }

    record PassedDecision(net.methanium.veiled.game.history.action.AbilityDecisionRecord decision, int round) {}

    public interface Commitment {
        void commit(GameSession session, NightDecisionCoordinator coordinator);
        int selectionCursor();
    }

    static final class DecisionCommit implements Commitment {
        private final List<PassedDecision> passed;
        private int cursor;
        private List<LockedNightAction> selected = List.of();
        private int selectionCursor;

        void admit(List<LockedNightAction> selected) { this.selected = List.copyOf(selected); }
        @Override public int selectionCursor() { return selectionCursor; }

        DecisionCommit(List<PassedDecision> passed) { this.passed = List.copyOf(passed); }

        @Override public void commit(GameSession session, NightDecisionCoordinator coordinator) {
            while (cursor < passed.size()) {
                var value = passed.get(cursor++);
                var decision = value.decision();
                session.adminDecisionProvenance().execution(decision.actor(), decision.abilityInstanceId(), decision.executionId());
                session.ledger().abilityDecision(session.factContext(), decision);
                session.ledger().actionResolution(session.factContext(), new net.methanium.veiled.game.history.action.ActionResolutionRecord(
                    decision.executionId(), decision.actor(), decision.abilityInstanceId(), decision.abilityId(), value.round(),
                    net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION,
                    net.methanium.veiled.game.history.action.ActionResolutionStatus.PASSED, List.of()));
            }
            while (selectionCursor < selected.size()) {
                coordinator.commit(selected.get(selectionCursor++));
                session.resolution().pump();
                if (!session.resolution().stable()) return;
            }
        }
    }

    private final GameSession session;
    private final NightResolver resolver;
    private final NightDecisionCoordinator coordinator;
    private final net.methanium.veiled.game.mechanics.choice.ChoiceBoundaryId choiceBoundary;
    private PreparationStep step = PreparationStep.FREEZE_INPUTS;
    private List<NightSelection> frozen = List.of();
    private List<LockedNightAction> admitted = List.of();
    private Commitment decisions;
    private int controlCursor;
    private boolean collectiveCommitted;
    private boolean resolverStarted;
    private String failure;

    public NightPreparation(GameSession session, NightResolver resolver, NightDecisionCoordinator coordinator) {
        this.session = session;
        this.resolver = resolver;
        this.coordinator = coordinator;
        choiceBoundary = session.choices().preparationBoundary();
    }

    public PreparationStep step() { return step; }
    public List<NightSelection> frozen() { return frozen; }
    public List<LockedNightAction> admitted() { return admitted; }
    public int commitmentCursor() { return decisions == null ? 0 : decisions.selectionCursor(); }
    public boolean resolverStarted() { return resolverStarted; }
    public String failure() { return failure; }

    public void advance() {
        if (failure != null) throw new IllegalStateException(failure);
        try {
            advanceSteps();
        } catch (RuntimeException exception) {
            failure = step + ":" + exception;
            throw exception;
        }
    }

    private void advanceSteps() {
        while (step != PreparationStep.DONE) {
            if (session.resolution().status() == ResolutionStatus.FAILED)
                throw new IllegalStateException("Night preparation failed: " + session.resolution().failure());
            if (!session.resolution().stable()) return;
            switch (step) {
                case FREEZE_INPUTS -> {
                    frozen = coordinator.freeze();
                    decisions = coordinator.commitment();
                    session.collectiveNightActions().freeze();
                    session.choices().closeBoundary(choiceBoundary);
                    step = PreparationStep.SETTLE_DUE_CHOICES;
                    session.resolution().pump();
                }
                case SETTLE_DUE_CHOICES -> {
                    if (session.choices().pendingAtBoundary(choiceBoundary))
                        throw new IllegalStateException("Due choices have unresolved dependencies");
                    step = PreparationStep.CHECK_OUTCOME;
                }
                case CHECK_OUTCOME -> {
                    decisions.commit(session, coordinator);
                    if (session.checkWinConditions()) {
                        admitted = List.of();
                        step = PreparationStep.DONE;
                        session.beginGameEnd();
                        return;
                    }
                    step = PreparationStep.ADMIT_ACTIONS;
                }
                case ADMIT_ACTIONS -> {
                    admitted = coordinator.admit(frozen);
                    session.collectiveNightActions().admit();
                    step = PreparationStep.COMMIT_SELECTION_EFFECTS;
                }
                case COMMIT_SELECTION_EFFECTS -> {
                    if (!collectiveCommitted) {
                        collectiveCommitted = true;
                        session.collectiveNightActions().lock();
                        session.resolution().pump();
                        if (!session.resolution().stable()) return;
                    }
                    decisions.commit(session, coordinator);
                    if (!session.resolution().stable()) return;
                    step = PreparationStep.RESOLVE_NIGHT_CONTROLS;
                }
                case RESOLVE_NIGHT_CONTROLS -> {
                    while (controlCursor < admitted.size()) {
                        var action = admitted.get(controlCursor++);
                        if (action.ability().definition().resolutionTiming()
                                != net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming.NIGHT_LOCK) continue;
                        session.resolution().enqueueChoiceEvaluation(new AbilityExecutor(session).beginLocked(action).map(List::of), () -> {});
                        session.resolution().pump();
                        if (!session.resolution().stable()) return;
                    }
                    step = PreparationStep.START_RESOLVER;
                }
                case START_RESOLVER -> {
                    resolver.begin(admitted.stream().filter(action -> action.ability().definition().resolutionTiming()
                        == net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming.NIGHT_END).toList());
                    resolverStarted = true;
                    step = PreparationStep.DONE;
                }
                case DONE -> { }
            }
        }
    }
}
