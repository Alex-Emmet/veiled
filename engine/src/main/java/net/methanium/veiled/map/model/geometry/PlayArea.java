package net.methanium.veiled.map.model.geometry;

import net.methanium.veiled.map.model.position.PositionRegion;

/** Horizontal gameplay geometry. Cartographic regions may use the same shapes independently. */
public sealed interface PlayArea permits CircularPlayArea, RectangleArea, PolygonArea {
    boolean contains(double x, double z);
    boolean contains(PositionRegion region);
    Bounds2D bounds();
    boolean intersectsChunk(int chunkX, int chunkZ);
    PlayArea translated(double dx, double dz);
    default double centerX() { var bounds = bounds(); return (bounds.minX() + bounds.maxX()) / 2; }
    default double centerZ() { var bounds = bounds(); return (bounds.minZ() + bounds.maxZ()) / 2; }
    /** Half of the longest bounding-box side, for overview scales, never containment. */
    default double radius() { var bounds = bounds(); return Math.max(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ()) / 2; }
}
