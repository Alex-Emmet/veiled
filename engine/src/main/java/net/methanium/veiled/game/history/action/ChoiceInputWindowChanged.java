package net.methanium.veiled.game.history.action;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.mechanics.choice.ChoiceBoundaryId;

public record ChoiceInputWindowChanged(
        UUID choiceId, UUID owner, ChoiceBoundaryId window, Transition transition,
        long deadlineTick, long remainingTicks) implements HistoryFact {
    public enum Transition { OPENED, SUSPENDED, RESUMED }

    public ChoiceInputWindowChanged {
        Objects.requireNonNull(choiceId);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(window);
        Objects.requireNonNull(transition);
        if (remainingTicks < 0) throw new IllegalArgumentException("Remaining ticks must not be negative");
    }
}
