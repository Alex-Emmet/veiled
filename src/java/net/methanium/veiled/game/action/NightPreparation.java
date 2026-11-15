package net.methanium.veiled.game.action;

import java.util.List;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.resolution.ResolutionStatus;

/** One retained transaction per night. Budget deferral never replays a completed step. */
public final class NightPreparation {
    public enum PreparationStep {
        FREEZE_INPUTS, SETTLE_DUE_CHOICES, CHECK_OUTCOME, ADMIT_ACTIONS,
        COMMIT_SELECTION_EFFECTS, RESOLVE_NIGHT_CONTROLS, START_RESOLVER, DONE
    }

    record PassedDecision(net.methanium.veiled.game.history.AbilityDecisionRecord decision, int round) {}

    static final class DecisionCommit {
        private final List<PassedDecision> passed;
        private int cursor;
        private List<LockedNightAction> selected = List.of();
        private int selectionCursor;

        void admit(List<LockedNightAction> selected) { this.selected = List.copyOf(selected); }
        int selectionCursor() { return selectionCursor; }

        DecisionCommit(List<PassedDecision> passed) { this.passed = List.copyOf(passed); }

        void commit(GameSession session) {
            while (cursor < passed.size()) {
                var value = passed.get(cursor++);
                var decision = value.decision();
                session.adminDecisionProvenance().execution(decision.actor(), decision.abilityInstanceId(), decision.executionId());
                session.ledger().abilityDecision(session.factContext(), decision);
                session.ledger().actionResolution(session.factContext(), new net.methanium.veiled.game.history.ActionResolutionRecord(
                    decision.executionId(), decision.actor(), decision.abilityInstanceId(), decision.abilityId(), value.round(),
                    net.methanium.veiled.game.MatchPhase.NIGHT_SELECTION,
                    net.methanium.veiled.game.history.ActionResolutionStatus.PASSED, List.of()));
            }
            while (selectionCursor < selected.size()) {
                session.actions().commit(selected.get(selectionCursor++));
                session.resolution().pump();
                if (!session.resolution().stable()) return;
            }
        }
    }

    private final GameSession session;
    private final NightResolver resolver;
    private PreparationStep step = PreparationStep.FREEZE_INPUTS;
    private List<NightSelection> frozen = List.of();
    private List<LockedNightAction> admitted = List.of();
    private DecisionCommit decisions;
    private int controlCursor;
    private boolean collectiveCommitted;
    private boolean resolverStarted;
    private String failure;

    public NightPreparation(GameSession session, NightResolver resolver) {
        this.session = session;
        this.resolver = resolver;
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
                    frozen = session.actions().freeze();
                    decisions = session.actions().decisionCommit();
                    session.collectiveNightActions().freeze();
                    session.choices().closeBoundary();
                    step = PreparationStep.SETTLE_DUE_CHOICES;
                    session.resolution().pump();
                }
                case SETTLE_DUE_CHOICES -> {
                    if (!session.choices().pending().isEmpty())
                        throw new IllegalStateException("Due choices have unresolved dependencies");
                    step = PreparationStep.CHECK_OUTCOME;
                }
                case CHECK_OUTCOME -> {
                    decisions.commit(session);
                    if (session.checkWinConditions()) {
                        admitted = List.of();
                        step = PreparationStep.DONE;
                        session.beginGameEnd();
                        return;
                    }
                    step = PreparationStep.ADMIT_ACTIONS;
                }
                case ADMIT_ACTIONS -> {
                    admitted = session.actions().admit(frozen);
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
                    decisions.commit(session);
                    if (!session.resolution().stable()) return;
                    step = PreparationStep.RESOLVE_NIGHT_CONTROLS;
                }
                case RESOLVE_NIGHT_CONTROLS -> {
                    while (controlCursor < admitted.size()) {
                        var action = admitted.get(controlCursor++);
                        if (action.ability().definition().resolutionTiming()
                                != net.methanium.veiled.game.ability.ResolutionTiming.NIGHT_LOCK) continue;
                        session.applyAbilityResolutions(List.of(new AbilityExecutor(session).executeLocked(action)),
                            net.methanium.veiled.game.DeathCause.ABILITY);
                        if (!session.resolution().stable()) return;
                    }
                    step = PreparationStep.START_RESOLVER;
                }
                case START_RESOLVER -> {
                    resolver.begin(admitted.stream().filter(action -> action.ability().definition().resolutionTiming()
                        == net.methanium.veiled.game.ability.ResolutionTiming.NIGHT_END).toList());
                    resolverStarted = true;
                    step = PreparationStep.DONE;
                }
                case DONE -> { }
            }
        }
    }
}
