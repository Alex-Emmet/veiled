package net.methanium.veiled.game.mechanics.resolution;

import java.util.Objects;
import java.util.UUID;

public record PublicResolutionProgress(State state, UUID incidentId) {
    public enum State { READY, PROCESSING, FAILED }

    public static final PublicResolutionProgress READY = new PublicResolutionProgress(State.READY, null);
    public static final PublicResolutionProgress PROCESSING = new PublicResolutionProgress(State.PROCESSING, null);

    public PublicResolutionProgress {
        Objects.requireNonNull(state);
        if ((state == State.FAILED) != (incidentId != null)) {
            throw new IllegalArgumentException("Only failed resolution has an incident ID");
        }
    }
}
