package net.methanium.veiled.game.session.ending;

import java.util.Objects;

public sealed interface MatchEndPreparation {
    record Pending() implements MatchEndPreparation {}

    record Ready(MatchEndPresentation plan) implements MatchEndPreparation {
        public Ready { Objects.requireNonNull(plan); }
    }

    record Failed(RuntimeException failure, MatchEndPresentation fallback) implements MatchEndPreparation {
        public Failed {
            Objects.requireNonNull(failure);
            Objects.requireNonNull(fallback);
        }
    }
}
