package net.methanium.veiled.position;

import java.util.Objects;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;

// The target is the destination and fallback anchor; the constraint is the containment or arrival predicate.
public record PositionAssignment(
    PositionKind kind,
    PositionRegion target,
    PositionConstraint constraint,
    ContainmentMode containmentMode
) {
    public PositionAssignment {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(target);
        Objects.requireNonNull(constraint);
        Objects.requireNonNull(containmentMode);
    }
}
