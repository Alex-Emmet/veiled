package net.methanium.veiled.map.publication;

import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;

@FunctionalInterface
public interface ReservedPublicationRecovery {
    CompletableFuture<Boolean> reconcile(MapStorageCoordinator.Reservation reservation, String mapId);

    default CompletableFuture<Boolean> reconcile(MapStorageCoordinator.Reservation reservation, MapDefinition requested) {
        return reconcile(reservation, requested.id());
    }

    default PublicationRecoveryEvidence evidence(MapDefinition requested) {
        return PublicationRecoveryEvidence.UNKNOWN;
    }
}
