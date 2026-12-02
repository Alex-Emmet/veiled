package net.methanium.veiled.game.history.action;

import java.util.Objects;
import java.util.UUID;

public record ActionInterruption(Cause cause, Stage stage, UUID incidentId, boolean effectsApplied) {
    public enum Cause { MATCH_ENDED, RESOLUTION_FAILED }
    public enum Stage { EVALUATION, APPLICATION }

    public ActionInterruption {
        Objects.requireNonNull(cause);
        Objects.requireNonNull(stage);
        if ((cause == Cause.RESOLUTION_FAILED) != (incidentId != null))
            throw new IllegalArgumentException("Resolution failures require their original incident ID");
        if (effectsApplied && stage != Stage.APPLICATION)
            throw new IllegalArgumentException("Effects can only commit during application");
    }
}
