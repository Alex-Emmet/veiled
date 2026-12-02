package net.methanium.veiled.game.mechanics.choice;

import java.util.Objects;

public sealed interface ChoiceInputClose {
    record AtBoundary(ChoiceBoundaryId boundary) implements ChoiceInputClose {}
    record UntilAnswered() implements ChoiceInputClose {}
    record WhenOpened(ChoiceBoundaryId window, long durationTicks) implements ChoiceInputClose {
        public WhenOpened {
            Objects.requireNonNull(window);
            if (durationTicks < 0) throw new IllegalArgumentException("Duration must not be negative");
        }
    }

    record AtDeadline(ChoiceBoundaryId window, long tick) implements ChoiceInputClose {}
}
