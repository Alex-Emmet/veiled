package net.methanium.veiled.map;

public record PositionRegion(
    String levelId,

    double x,
    double y,
    double z,

    float yaw,
    float pitch,

    double radius
) {}