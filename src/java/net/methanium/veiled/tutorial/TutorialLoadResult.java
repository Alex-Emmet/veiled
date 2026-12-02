package net.methanium.veiled.tutorial;

import java.io.IOException;
import java.util.Objects;

sealed interface TutorialLoadResult {
    record Missing() implements TutorialLoadResult {}

    record Loaded(TutorialProgress progress) implements TutorialLoadResult {
        public Loaded { Objects.requireNonNull(progress); }
    }

    record Invalid(InvalidReason reason, String digest) implements TutorialLoadResult {}

    record Unavailable(IOException failure) implements TutorialLoadResult {}

    enum InvalidReason {
        TOO_LARGE, MALFORMED, IDENTITY_MISMATCH, INVALID_CHECKPOINT
    }
}
