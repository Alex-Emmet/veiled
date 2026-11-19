package net.methanium.veiled.client.voice;

import net.minecraft.world.phys.Vec3;

public record VoiceRenderParameters(Vec3 apparentPosition, double pathLength, double transmissionGain,
                                    double directionalGain, long geometryRevision, long routeId, String routeKey,
                                    long endpointsObservedNanos, long geometryCapturedNanos, boolean portalCrossed) {
    public VoiceRenderParameters(Vec3 apparentPosition, double pathLength, double transmissionGain,
            double directionalGain, long geometryRevision, long routeId, String routeKey,
            long endpointsObservedNanos, long geometryCapturedNanos) {
        this(apparentPosition, pathLength, transmissionGain, directionalGain, geometryRevision, routeId, routeKey,
            endpointsObservedNanos, geometryCapturedNanos, false);
    }

    public VoiceRenderParameters(Vec3 apparentPosition, double pathLength, double transmissionGain,
                                 double directionalGain, long geometryRevision, long routeId) {
        this(apparentPosition, pathLength, transmissionGain, directionalGain, geometryRevision, routeId,
            Long.toString(routeId), -1, -1);
    }

    public VoiceRenderParameters {
        if (apparentPosition == null || routeKey == null || !Double.isFinite(apparentPosition.x)
                || !Double.isFinite(apparentPosition.y) || !Double.isFinite(apparentPosition.z)
                || !Double.isFinite(pathLength) || pathLength < 0
                || !Double.isFinite(transmissionGain) || transmissionGain < 0
                || !Double.isFinite(directionalGain) || directionalGain < 0)
            throw new IllegalArgumentException("Invalid voice render parameters");
    }
}
