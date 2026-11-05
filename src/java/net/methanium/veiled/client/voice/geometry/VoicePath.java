package net.methanium.veiled.client.voice.geometry;

import java.util.List;
import net.minecraft.world.phys.Vec3;

public record VoicePath(boolean direct, List<Vec3> points, Vec3 apparentSource,
                        double pathLength, double transmissionGain, String routeKey) {
    public VoicePath(boolean direct, List<Vec3> points, Vec3 apparentSource,
                     double pathLength, double transmissionGain) {
        this(direct, points, apparentSource, pathLength, transmissionGain, direct ? "direct" : "unlocalized");
    }

    public VoicePath {
        points = List.copyOf(points);
        if (points.size() < 2 || apparentSource == null || routeKey == null || !Double.isFinite(pathLength) || pathLength < 0
                || !Double.isFinite(transmissionGain) || transmissionGain < 0 || transmissionGain > 1)
            throw new IllegalArgumentException("Invalid acoustic path");
    }

    public Vec3 firstWaypoint() { return points.get(1); }

    public long routeId() {
        return routeKey.hashCode();
    }
}
