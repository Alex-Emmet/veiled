package net.methanium.veiled.server.lobby;

import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.server.lobby.content.HostContentSnapshot;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class LobbySealOperations {
    private final LobbyReleaseStore store;
    private final LobbyReleaseCommitter committer;
    private final SpatialArtifactPins pins;
    private final Map<String, LobbyReleaseCommitter.Attempt> unresolved = new HashMap<>();

    LobbySealOperations(LobbyReleaseStore store, SpatialArtifactPins pins) {
        this.store = store;
        this.pins = pins;
        committer = new LobbyReleaseCommitter(store, new LobbyReleaseCommitter.FileOperations() {});
    }

    LobbyReleaseCodec.Document prepare(String releaseId, MapDefinition definition, PrimaryLobbyHostContract host,
            HostContentSnapshot content) throws IOException {
        try (var pin = pins.pin(definition.worldTemplateId(), definition.artifactRevision())) {
            var release = store.snapshot(releaseId, definition, host, content);
            store.requireCurrentPublication(release);
            return LobbyReleaseCodec.decode(releaseId, LobbyReleaseCodec.encode(release));
        }
    }

    LobbyArtifactInventory.Paged stageInventory(LobbyReleaseCodec.Document document, java.nio.file.Path staging,
            IoCancellation cancellation) throws IOException {
        var identity = document.identity();
        try (var pin = pins.pin(identity.templateId(), identity.artifactRevision())) {
            store.requireCurrentPublication(document.release());
            var inventory = store.stageInventoryAssets(document.release(), staging, cancellation);
            store.requireCurrentPublication(document.release());
            cancellation.check();
            return inventory;
        }
    }

    DurableWriteResult<LobbyReleaseCodec.Document> publish(UUID operationId, LobbyReleaseCodec.Document document) throws IOException {
        var releaseId = document.release().releaseId();
        var identity = document.identity();
        var pin = pins.pin(identity.templateId(), identity.artifactRevision());
        DurableWriteResult<LobbyReleaseCodec.Document> result;
        try {
            result = store.writeLocked(() -> {
                if (unresolved.containsKey(releaseId)) throw new IOException("Reconcile the unresolved seal for " + releaseId);
                store.requireCurrentPublication(document.release());
                store.verify(document.release());
                var attempt = committer.prepare(operationId, document);
                return apply(releaseId, attempt, committer.seal(attempt));
            });
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(pin, failure);
            throw failure;
        }

        try {
            pin.close();
        } catch (Exception failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not release temporary seal retention for {}", releaseId, failure);
        }
        return result;
    }

    DurableWriteResult<LobbyReleaseCodec.Document> reconcile(String releaseId, UUID operationId) throws IOException {
        return store.writeLocked(() -> {
            var attempt = unresolved.get(releaseId);
            if (attempt == null || !attempt.identity().operationId().equals(operationId)) {
                throw new IOException("Unknown seal operation");
            }
            return apply(releaseId, attempt, committer.reconcile(attempt, null));
        });
    }

    private DurableWriteResult<LobbyReleaseCodec.Document> apply(String releaseId, LobbyReleaseCommitter.Attempt attempt,
            DurableWriteResult<LobbyReleaseCodec.Document> result) {
        var retentionOwner = "lobby-release-seal:" + store.path(releaseId);
        if (result instanceof DurableWriteResult.Unresolved<LobbyReleaseCodec.Document>) {
            unresolved.put(releaseId, attempt);
            var identity = attempt.candidate().identity();
            pins.retain(retentionOwner, Set.of(new SpatialArtifactPins.ArtifactKey(identity.templateId(), identity.artifactRevision())), false);
        } else {
            if (result instanceof DurableWriteResult.Committed<LobbyReleaseCodec.Document>) {
                store.inventory().rebuild(new IoCancellation());
            }
            unresolved.remove(releaseId);
            pins.retain(retentionOwner, Set.of(), true);
        }
        return result;
    }
}
