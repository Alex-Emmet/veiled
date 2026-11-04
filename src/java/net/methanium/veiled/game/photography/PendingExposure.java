package net.methanium.veiled.game.photography;

import java.util.UUID;

public record PendingExposure(UUID exposureId, UUID playerId, UUID cameraId, UUID filmId, UUID lensId,
        double focalLengthMm, boolean flash, long requestTick) {}
