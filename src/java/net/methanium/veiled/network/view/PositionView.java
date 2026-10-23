package net.methanium.veiled.network.view;

import net.methanium.veiled.map.PositionKind;

public record PositionView(
    PositionKind kind,
    String levelId,
    double x,
    double y,
    double z,
    double radius,
    long arrivalTicksRemaining,
    boolean atRequiredPosition
) {}
