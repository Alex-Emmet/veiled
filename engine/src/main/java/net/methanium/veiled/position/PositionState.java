package net.methanium.veiled.position;

import java.util.Objects;

public record PositionState(
    long revision,
    PositionAssignment assignment,
    PositionTransition transition,
    boolean containmentActive
) {
    public PositionState {
        Objects.requireNonNull(assignment);
        if (containmentActive && assignment.containmentMode() == ContainmentMode.NONE)
            throw new IllegalArgumentException("A free assignment cannot contain the player");
        if (containmentActive && transition != null)
            throw new IllegalArgumentException("An active containment cannot have an arrival deadline");
        if (assignment.containmentMode() == ContainmentMode.IMMEDIATE && transition != null)
            throw new IllegalArgumentException("Immediate containment cannot be a travel assignment");
        if (assignment.containmentMode() == ContainmentMode.IMMEDIATE && !containmentActive)
            throw new IllegalArgumentException("Immediate containment must be logically active");
    }
}
