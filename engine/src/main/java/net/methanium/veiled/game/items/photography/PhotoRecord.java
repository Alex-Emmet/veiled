package net.methanium.veiled.game.items.photography;

import java.util.UUID;

public record PhotoRecord(UUID photoId, UUID matchId, UUID photographer, long captureTick,
        FilmState.Type filmType, UUID cameraId, UUID lensId, double focalLengthMm,
        String contentHash, boolean developed, String dimension, double x, double y, double z,
        float yaw, float pitch, String phase, UUID targetEntityId) {
    public PhotoRecord(UUID photoId, UUID matchId, UUID photographer, long captureTick,
            FilmState.Type filmType, UUID cameraId, UUID lensId, double focalLengthMm,
            String contentHash, boolean developed) {
        this(photoId, matchId, photographer, captureTick, filmType, cameraId, lensId, focalLengthMm,
            contentHash, developed, "", 0, 0, 0, 0, 0, "", null);
    }
}
