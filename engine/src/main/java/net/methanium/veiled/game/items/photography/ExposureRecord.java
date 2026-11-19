package net.methanium.veiled.game.items.photography;

import java.util.UUID;

public record ExposureRecord(UUID exposureId, UUID photographer, UUID cameraId, UUID filmId,
        UUID photoId, UUID cassetteId, ExposureStatus status, String storedImageHash) {
    public ExposureRecord(UUID exposureId, UUID photographer, UUID cameraId, UUID filmId,
            UUID photoId, UUID cassetteId, ExposureStatus status) {
        this(exposureId, photographer, cameraId, filmId, photoId, cassetteId, status, null);
    }
}
