package net.methanium.veiled.position.boundary;

import java.util.List;

// Legs are ordered displacements, each starting at the end of the preceding leg.
public record BoundaryMove(BoundaryVector delta, List<BoundaryVector> legs,
                           List<BoundaryContact> contacts, boolean budgetExhausted) {
    public BoundaryMove {
        legs = List.copyOf(legs);
        contacts = List.copyOf(contacts);
    }
}
