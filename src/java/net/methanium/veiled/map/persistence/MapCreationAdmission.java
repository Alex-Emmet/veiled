package net.methanium.veiled.map.persistence;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.server.runtime.VeiledOperationException;

public final class MapCreationAdmission {
    public record Check(MapStorageCoordinator.Reservation reservation, CompletableFuture<Void> verified) {}

    private final MapStorageCoordinator storage;
    private final Consumer<String> verifyStored;

    public MapCreationAdmission(MapStorageCoordinator storage, MapSaveTransactionStore saves,
            WorldTemplateStore templates, AcousticArtifactStore acoustics) {
        this(storage, id -> {
            boolean pending = saves.hasTransactionForTemplate(id);
            if (templates.hasRevisionDirectory(id)
                    || templates.matchVariants().hasRevisionDirectory(id)
                    || acoustics.hasRevisions(id)
                    || acoustics.navigationArtifacts().hasRevisions(id)
                    || saves.hasAbandonedTemplate(id)
                    || pending) {
                throw VeiledOperationException.translated("error.veiled.map.duplicate_id", id);
            }
        });
    }

    MapCreationAdmission(MapStorageCoordinator storage, Consumer<String> verifyStored) {
        this.storage = storage;
        this.verifyStored = verifyStored;
    }

    public Check begin(String id) {
        var reservation = storage.reserve(id, id);
        CompletableFuture<Void> verified = null;
        try {
            verified = storage.submit(reservation, () -> {
                verifyStored.accept(id);
                return null;
            });
        } finally {
            if (verified == null) reservation.close();
        }
        return new Check(reservation, verified);
    }
}
