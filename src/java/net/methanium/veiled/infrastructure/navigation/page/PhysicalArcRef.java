package net.methanium.veiled.infrastructure.navigation.page;

import java.util.Objects;

public record PhysicalArcRef(NavigationNodeRef from, long outgoingOrdinal) {
    public PhysicalArcRef {
        Objects.requireNonNull(from);
        if (outgoingOrdinal < 0) throw new IllegalArgumentException("Negative physical arc ordinal");
    }
}
