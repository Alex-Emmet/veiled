package net.methanium.veiled.game.photography;

import java.util.UUID;

public record PhotoRecord(UUID photoId, UUID matchId, UUID photographer, long captureTick,
        FilmState.Type filmType, UUID cameraId, UUID lensId, double focalLengthMm,
        String contentHash, boolean developed) {}
