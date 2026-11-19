package net.methanium.veiled.map.publication;

import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.persistence.MapStorageCoordinator;

@FunctionalInterface
public interface ReservedPublicationRecovery {
    CompletableFuture<Boolean> reconcile(MapStorageCoordinator.Reservation reservation, String mapId);

    default PublicationRecoveryEvidence evidence(net.methanium.veiled.map.model.MapDefinition requested) {
        return PublicationRecoveryEvidence.UNKNOWN;
    }
}
