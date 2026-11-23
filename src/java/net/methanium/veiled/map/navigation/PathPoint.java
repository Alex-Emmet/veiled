package net.methanium.veiled.map.navigation;

import java.util.Objects;
import java.util.UUID;

public record PathPoint(UUID id, double x, double y, double z) {
    public PathPoint {
        Objects.requireNonNull(id);
        if (!Double.isFinite(x) || !Double.isFinite(y)
                || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Non-finite path point");
        }
        x = x == 0.0 ? 0.0 : x;
        y = y == 0.0 ? 0.0 : y;
        z = z == 0.0 ? 0.0 : z;
    }
}
