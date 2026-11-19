package net.methanium.veiled.position;

import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;

public record PositionAssignment(
    PositionKind kind,
    PositionRegion target,
    PositionConstraint constraint,
    PositionLockMode lockMode
) {}
