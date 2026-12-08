package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;

import java.util.Objects;

public record PhysicalArcRef(NavigationNodeRef from, long outgoingOrdinal) {
    public PhysicalArcRef {
        Objects.requireNonNull(from);
        if (outgoingOrdinal < 0) throw new IllegalArgumentException("Negative physical arc ordinal");
    }
}
