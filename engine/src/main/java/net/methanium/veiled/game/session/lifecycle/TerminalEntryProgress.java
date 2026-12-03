package net.methanium.veiled.game.session.lifecycle;

import java.util.EnumSet;
import net.methanium.veiled.game.session.state.GameSession;

final class TerminalEntryProgress {
    enum Step { DEATHS, LIFE_STATES, CHOICES, LOCKS, VIEWS }

    private final EnumSet<Step> accepted = EnumSet.noneOf(Step.class);

    void advanceFacts(GameSession session) {
        accept(Step.DEATHS, session::announceDeaths);
        accept(Step.LIFE_STATES, session.presentation()::revealAllLifeStates);
        accept(Step.CHOICES, session.choices()::revealConcealedSelections);
        accept(Step.LOCKS, session.positionController()::clearLocks);
    }

    void accept(Step step, Runnable action) {
        if (accepted.contains(step)) return;
        action.run();
        accepted.add(step);
    }

    boolean factsSettled() {
        return accepted.containsAll(EnumSet.range(Step.DEATHS, Step.LOCKS));
    }

    boolean complete() { return accepted.contains(Step.VIEWS); }
}
