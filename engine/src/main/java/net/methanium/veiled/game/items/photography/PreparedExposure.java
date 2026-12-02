package net.methanium.veiled.game.items.photography;

import java.util.UUID;

/** Immutable authority-thread reservation for one storage operation. */
public record PreparedExposure(UUID matchId, UUID photographer, UUID exposureId, UUID photoId,
        UUID token, FilmState.Type filmType, long cameraRevision, long filmRevision) {}
