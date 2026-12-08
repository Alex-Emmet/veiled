package net.methanium.veiled.game.items.photography;

import java.util.Objects;
import java.util.UUID;

public record PendingExposure(UUID exposureId, UUID playerId, UUID cameraId, UUID filmId, UUID lensId,
        double focalLengthMm, boolean flash, CaptureContext context) {
    public PendingExposure {
        Objects.requireNonNull(context);
    }

    public long requestTick() { return context.tick(); }
}
