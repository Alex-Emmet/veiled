package net.methanium.veiled.position;

import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.map.PositionRegion;

public record PositionAssignment(
    PositionKind kind,
    PositionRegion target,
    PositionConstraint constraint,
    PositionLockMode lockMode
) {}
