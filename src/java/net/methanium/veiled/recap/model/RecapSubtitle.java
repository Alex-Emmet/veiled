package net.methanium.veiled.recap.model;

import java.util.List;
import java.util.Objects;

public record RecapSubtitle(RecapMessage message, List<Long> supportingFactIds) {
    public RecapSubtitle { Objects.requireNonNull(message); supportingFactIds = List.copyOf(supportingFactIds); }
}
