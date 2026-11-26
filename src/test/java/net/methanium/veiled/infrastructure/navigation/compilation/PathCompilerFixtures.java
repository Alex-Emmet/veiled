package net.methanium.veiled.infrastructure.navigation.compilation;

import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.methanium.veiled.map.navigation.PathPoint;

final class PathCompilerFixtures {
    static PathPoint point(long id, double x, double y, double z) {
        return new PathPoint(new UUID(0, id), x, y, z);
    }

    static PositionRegion region(double x, double y, double z, double radius, double vertical) {
        return new PositionRegion(new PositionTarget(new PositionAnchor(x, y, z, 0, 0), radius, vertical));
    }

    private PathCompilerFixtures() {}
}
