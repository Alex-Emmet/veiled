package net.methanium.veiled.game.items.photography;

import java.util.UUID;

public sealed interface UploadPreparation {
    record Start(PreparedExposure reservation) implements UploadPreparation {}
    record Processing(UUID token) implements UploadPreparation {}
    record Stored(UUID exposureId) implements UploadPreparation {}
    record Completed(UUID cassetteId) implements UploadPreparation {}
}
