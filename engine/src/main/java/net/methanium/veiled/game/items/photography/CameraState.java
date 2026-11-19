package net.methanium.veiled.game.items.photography;

import java.util.UUID;

public record CameraState(UUID cameraId, double focalLengthMm) {
    public CameraState {
        if (cameraId == null || !Double.isFinite(focalLengthMm) || focalLengthMm <= 0) {
            throw new IllegalArgumentException("Invalid camera state");
        }
    }
}
