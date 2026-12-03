package net.methanium.veiled.map.runtime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.publication.PublicationOutcome;
import net.methanium.veiled.server.runtime.VeiledOperationException;

final class EditorCheckpointReceipts {
    private final Map<String, EditorPublicationOperation> recoverySaves = new HashMap<>();
    private final Map<UUID, CompletableFuture<Void>> pendingRecoveries = new HashMap<>();
    private final MapAdministrationService maps;
    private final MapRepository repository;
    private final MapRevisionCommitter revisionCommitter;
    private final Executor serverTasks;
    private final Consumer<MapEditorWorkspace> retireIfIdle;
    private final BiConsumer<MapEditorWorkspace, EditorPublicationOperation> releaseCheckpointIfSaved;

    EditorCheckpointReceipts(MapAdministrationService maps, MapRepository repository, MapRevisionCommitter revisionCommitter,
            Executor serverTasks, Consumer<MapEditorWorkspace> retireIfIdle,
            BiConsumer<MapEditorWorkspace, EditorPublicationOperation> releaseCheckpointIfSaved) {
        this.maps = maps;
        this.repository = repository;
        this.revisionCommitter = revisionCommitter;
        this.serverTasks = serverTasks;
        this.retireIfIdle = retireIfIdle;
        this.releaseCheckpointIfSaved = releaseCheckpointIfSaved;
    }

    boolean requiresRecovery(String mapId) { return recoverySaves.containsKey(mapId); }

    boolean recovering(UUID workspaceId) { return pendingRecoveries.containsKey(workspaceId); }

    boolean recovering(RuntimeMap runtime) {
        return pendingRecoveries.keySet().stream().anyMatch(id -> maps.workspace(id).runtime() == runtime);
    }

    boolean retains(RuntimeMap runtime) {
        return recoverySaves.values().stream().anyMatch(save -> save.runtime == runtime);
    }

    boolean settled() { return pendingRecoveries.isEmpty() && recoverySaves.isEmpty(); }

    void retain(MapEditorWorkspace workspace, EditorPublicationOperation save) {
        save.retainedProgress = workspace.progress();
        recoverySaves.put(workspace.mapId(), save);
    }

    void restoreRecovery(MapEditorWorkspace workspace) {
        var save = recoverySaves.get(workspace.mapId());
        if (save == null) return;
        workspace.restoreProgress(save.retainedProgress);
        maps.publishProgress(workspace);
        maps.publishWorkspaceChanged(workspace);
    }

    CompletableFuture<Void> recover(MapEditorWorkspace workspace) {
        var save = recoverySaves.get(workspace.mapId());
        if (save == null) throw VeiledOperationException.translated("error.veiled.map.publication_reconciliation_required");

        workspace.beginSave();
        try {
            maps.publishWorkspaceChanged(workspace);
            var result = revisionCommitter.recover(save.request.definition(), save.outcome).thenAcceptAsync(evidence -> {
                PublicationOutcome outcome;
                if (evidence.receipt() != null) {
                    adopt(workspace, save, evidence.receipt());
                    outcome = new PublicationOutcome.Committed(evidence.receipt(),
                        PublicationOutcome.Finalization.COMPLETE,
                        save.outcome instanceof PublicationOutcome.Committed committed
                            ? committed.diagnostics() : java.util.List.of());
                } else {
                    outcome = new PublicationOutcome.NotCommitted(save.request.definition(),
                        PublicationOutcome.Finalization.COMPLETE,
                        save.outcome instanceof PublicationOutcome.NotCommitted rejected
                            ? rejected.failure() : new IllegalStateException("Publication was not committed"));
                }
                workspace.finishProgress(save.operation, outcome);
                maps.publishProgress(workspace);
                recoverySaves.remove(workspace.mapId(), save);
                releaseSnapshotCartography(workspace, save);
                releaseCheckpointIfSaved.accept(workspace, save);
            }, serverTasks).whenCompleteAsync((ignored, failure) -> {
                pendingRecoveries.remove(workspace.id());
                workspace.endSave();
                maps.publishWorkspaceChanged(workspace);
                retireIfIdle.accept(workspace);
            }, serverTasks);
            pendingRecoveries.put(workspace.id(), result);
            if (result.isDone()) pendingRecoveries.remove(workspace.id(), result);
            return result.copy();
        } catch (RuntimeException | Error failure) {
            workspace.endSave();
            maps.publishWorkspaceChanged(workspace);
            throw failure;
        }
    }

    void adopt(MapEditorWorkspace workspace, EditorPublicationOperation save, MapRepository.PersistedDefinition receipt) {
        if (!receipt.equals(save.adopted)) {
            repository.installPersisted(receipt);
            save.adopted = receipt;
        }
        if (!save.baselineAdopted && maps.workspace(workspace.mapId()) == workspace && save.matchesLineage(workspace)) {
            var snapshot = save.sealedSnapshot;
            var savedState = snapshot == null ? save.savedState : snapshot.savedState();
            var capture = snapshot == null ? save.request.capture() : snapshot.request().capture();
            maps.acknowledgeCheckpoint(workspace.id(), receipt, savedState, capture.contentRevision());
            save.baselineAdopted = true;
        }
    }

    void releaseSnapshotCartography(MapEditorWorkspace workspace, EditorPublicationOperation save) {
        if (save.sealedSnapshot != null)
            workspace.document().releaseCartographyAfter(save.sealedSnapshot.cartography(), CompletableFuture.completedFuture(null));
    }
}
