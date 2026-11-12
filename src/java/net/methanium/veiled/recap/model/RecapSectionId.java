package net.methanium.veiled.recap.model;

import java.util.Objects;

public record RecapSectionId(int round, RecapSectionKind kind, long occurrence) {
    public RecapSectionId { Objects.requireNonNull(kind); }
}
