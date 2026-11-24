package net.methanium.veiled.map.runtime;

import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.EditorSaveState;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRequest;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.PanoramaStore;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds;

final class EditorCheckpointPublication {
    private static final long DRAFT_CHECKPOINT_INTERVAL_TICKS = 6_000;
    private final MinecraftServer server;
    private final MapAdministrationService maps;
    private final MapRepository repository;
    private final EditorInspectionWorlds worlds;
    private final MapRevisionCommitter revisionCommitter;
    private final EditorRuntimeRegistry runtimes;
    private final PanoramaStore panoramas;
    private final EditorRuntimeCleanup cleanup;
    private final java.util.function.Consumer<ServerPlayer> cancel;

    EditorCheckpointPublication(MinecraftServer server, MapAdministrationService maps, MapRepository repository,
            EditorInspectionWorlds worlds, MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes,
            PanoramaStore panoramas, EditorRuntimeCleanup cleanup, java.util.function.Consumer<ServerPlayer> cancel) {
        this.server = server;
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
        this.revisionCommitter = revisionCommitter;
        this.runtimes = runtimes;
        this.panoramas = panoramas;
        this.cleanup = cleanup;
        this.cancel = cancel;
    }
    private final java.util.ArrayDeque<net.methanium.veiled.infrastructure.navigation.storage.PathPreviewStore> retiredPreviews =
        new java.util.ArrayDeque<>();
    private CompletableFuture<Void> previewCleanup;

    private final Map<UUID, PendingMapSave> pendingSaves = new HashMap<>();
    private final Map<String, PendingMapSave> recoverySaves = new HashMap<>();
    private final Map<UUID, CompletableFuture<Void>> pendingRecoveries = new HashMap<>();
    private record CheckpointFingerprint(long documentRevision, long worldRevision) {}
    private final Map<UUID, CheckpointFingerprint> blockedCheckpoints = new HashMap<>();

    private static final class PendingMapSave {
        final MapSaveRequest request;
        final RuntimeMap runtime;
        CompletableFuture<net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology> compilation;
        CompletableFuture<Void> result;
        final UUID operation = UUID.randomUUID();
        net.methanium.veiled.map.publication.PublicationOutcome outcome;
        boolean timedOut;
        net.methanium.veiled.map.authoring.MapDraftState savedState;
        volatile net.methanium.veiled.infrastructure.navigation.storage.PathPreviewStore pathPreview;
        net.methanium.veiled.map.authoring.progress.EditorSaveProgress retainedProgress;

        PendingMapSave(MapSaveRequest request, RuntimeMap runtime) {
            this.request = request;
            this.runtime = runtime;
        }
    }

    public boolean hasPendingSave(UUID editor) {
        var workspace = maps.workspaceFor(editor);
        return workspace != null && (pendingSaves.containsKey(workspace.id()) || pendingRecoveries.containsKey(workspace.id()));
    }

    public java.util.List<String> saveDiagnostics() {
        return pendingSaves.values().stream().map(save -> {
            var request = save.request;
            var key = net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.publication(save.runtime.runtimeId(),
                 request.documentRevision(), request.worldRevision());
            var progress = worlds.editorAcousticProgress(key);
            return "map save=" + request.definition().id() + ", stage=" + maps.workspace(request.workspaceId()).saveState()
                + ", document revision=" + request.documentRevision() + ", world revision=" + request.worldRevision()
                + ", elapsed ms=" + maps.workspace(request.workspaceId()).saveStageElapsedNanos() / 1_000_000
                + ", progress=" + progress.map(Object::toString).orElse("finishing");
        }).toList();
    }

    void tick() {
        cleanRetiredPreviews();
        if (server.getTickCount() % DRAFT_CHECKPOINT_INTERVAL_TICKS == 0) checkpointDirtyWorkspaces();
        for (var save : java.util.List.copyOf(pendingSaves.values())) {
            if (save.compilation != null && !save.compilation.isDone()) {
                var workspace = maps.workspace(save.request.workspaceId());
                var key = net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.publication(save.runtime.runtimeId(),
                    save.request.documentRevision(), save.request.worldRevision());
                worlds.editorAcousticProgress(key).ifPresent(progress -> {
                    progress(workspace, save, progress.stage() == net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.BUILDING_ROOMS
                        ? net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COMPILING
                        : net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.CAPTURING);
                    workspace.saveStage(switch (progress.stage()) {
                    case LOADING_CHUNKS -> EditorSaveState.PREPARING;
                    case BUILDING_ROOMS -> EditorSaveState.COMPILING;
                    default -> EditorSaveState.CAPTURING;
                    });
                });
                long timeoutMillis = workspace.saveState() == EditorSaveState.PREPARING
                    ? worlds.preparationTimeouts().chunkLoadMillis() : worlds.preparationTimeouts().acousticMillis();
                if (!save.timedOut && workspace.saveStageElapsedNanos() > java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeoutMillis)) {
                    save.timedOut = true;
                    worlds.cancelPreparation(save.runtime);
                }
            }
        }
    }

    private void cleanRetiredPreviews() {
        if (previewCleanup != null && !previewCleanup.isDone()) return;
        var retired = retiredPreviews.peek();
        if (retired == null) return;
        previewCleanup = worlds.<Void>submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP, () -> {
            retired.close();
            return null;
        }).whenCompleteAsync((ignored, failure) -> {
            if (failure == null) retiredPreviews.remove();
            else if (!(net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure)
                    instanceof java.util.concurrent.RejectedExecutionException)) {
                retiredPreviews.remove();
                net.methanium.veiled.Veiled.LOGGER.warn("Could not remove retired editor path preview", failure);
            }
        }, server);
    }

    private void checkpointDirtyWorkspaces() {
        var checked = new java.util.HashSet<UUID>();
        for (RuntimeMap runtime : runtimes.snapshot().values()) {
            UUID workspaceId = runtimes.workspaceId(runtime);
            if (!checked.add(workspaceId) || pendingSaves.containsKey(workspaceId) || pendingRecoveries.containsKey(workspaceId)) continue;
            MapEditorWorkspace workspace;
            try { workspace = maps.workspace(workspaceId); }
            catch (RuntimeException missing) { continue; }
            if (workspace.state() != MapEditorWorkspace.State.READY || recoverySaves.containsKey(workspace.mapId())) continue;
            var participant = workspace.participants().stream()
                .map(session -> server.getPlayerList().getPlayer(session.administrator()))
                .filter(java.util.Objects::nonNull)
                .filter(player -> player.level() == runtime.level())
                .findFirst().orElse(null);
            if (participant == null) continue;
            var status = maps.status(participant.getUUID());
            if (status == null || !status.dirty()) continue;
            try {
                MapDefinition definition = maps.prepareDraftSave(participant);
                beginSave(participant, definition, MapSaveTransaction.SaveKind.DRAFT, false, true).whenComplete((ignored, failure) -> {
                    if (failure == null) blockedCheckpoints.remove(workspaceId);
                });
            } catch (RuntimeException failure) {
                var fingerprint = new CheckpointFingerprint(status.draftRevision(), runtimes.worldRevision(runtime));
                if (!fingerprint.equals(blockedCheckpoints.put(workspaceId, fingerprint))) {
                    net.methanium.veiled.Veiled.LOGGER.warn(
                        "Automatic draft checkpoint was blocked for map {}", workspace.mapId(), failure);
                }
            }
        }
    }

    public void save(ServerPlayer editor) {
        saveAndExitPrepared(editor, maps.prepareSave(editor));
    }

    public CompletableFuture<Void> checkpoint(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.PUBLISHED, false, false);
    }

    public CompletableFuture<Void> checkpointDraft(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.DRAFT, false, false);
    }

    public CompletableFuture<Void> checkpointDraftAndExit(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.DRAFT, true, false);
    }

    public CompletableFuture<Void> saveAndExitPrepared(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.PUBLISHED, true, false);
    }

    private CompletableFuture<Void> beginSave(ServerPlayer editor, MapDefinition proposed, MapSaveTransaction.SaveKind kind, boolean exitAfterSave, boolean automatic) {
        long publicationStarted = System.nanoTime(), publicationUnixMillis = System.currentTimeMillis();
        var workspace = maps.workspaceFor(editor.getUUID());
        workspace.requireEditable();
        if (recoverySaves.containsKey(workspace.mapId())) throw VeiledOperationException.translated("error.veiled.map.publication_reconciliation_required");
        var guard = EditorSaveGuard.acquire(workspace.runtime());
        try {
            workspace.beginSave();
            return beginGuardedSave(editor, proposed, kind, exitAfterSave, automatic, publicationStarted, publicationUnixMillis, workspace, guard);
        } catch (RuntimeException | Error failure) {
            guard.close();
            throw failure;
        }
    }

    private CompletableFuture<Void> beginGuardedSave(ServerPlayer editor, MapDefinition proposed,
            MapSaveTransaction.SaveKind kind, boolean exitAfterSave, boolean automatic, long publicationStarted, long publicationUnixMillis,
            net.methanium.veiled.map.authoring.MapEditorWorkspace workspace, EditorSaveGuard guard) {
        try {
        maps.publishWorkspaceChanged(workspace);
        UUID id = workspace.id();
        RuntimeMap runtime = workspace.runtime();
        var status = maps.status(editor.getUUID());
        long worldRevision = runtimes.worldRevision(runtime);
        var previous = repository.getEditable(proposed.id());
        var published = repository.get(proposed.id());
        boolean metadataOnly = workspace.document().persisted() && previous != null
            && previous.revision() == workspace.document().baseMapRevision()
            && proposed.revision() > previous.revision()
            && !workspace.hasWorldChanges(worldRevision) && proposed.sameGeometryAs(previous)
            && (kind == MapSaveTransaction.SaveKind.DRAFT || published != null
                && previous.artifactRevision() == published.artifactRevision()
                && proposed.sameGeometryAs(published) && worlds.hasCompiledAcoustics(published)
                && revisionCommitter.hasReadableNavigation(published));
        var definition = proposed.withArtifactRevision(metadataOnly ? previous.artifactRevision() : proposed.revision());
        var request = new MapSaveRequest(id, editor.getUUID(), status.draftRevision(), worldRevision, definition,
            kind, exitAfterSave);
        var save = new PendingMapSave(request, runtime);
        save.savedState = workspace.document().snapshot();
        pendingSaves.put(id, save);
        workspace.beginProgress(save.operation,
            kind == MapSaveTransaction.SaveKind.DRAFT ? net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Purpose.DRAFT
                : net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Purpose.PUBLISH,
            automatic ? net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Origin.AUTOMATIC_CHECKPOINT
                : net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Origin.USER);
        maps.publishProgress(workspace);
        try {
            workspace.saveStage(metadataOnly ? EditorSaveState.COMMITTING : EditorSaveState.CAPTURING);
            if (!metadataOnly && kind == MapSaveTransaction.SaveKind.PUBLISHED)
                progress(workspace, save, net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.CAPTURING);
            save.compilation = metadataOnly || kind == MapSaveTransaction.SaveKind.DRAFT ? CompletableFuture.completedFuture(null)
                : worlds.compileEditorAcoustics(runtime, definition,
                    net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.publication(runtime.runtimeId(), status.draftRevision(), worldRevision));
            save.result = save.compilation.handleAsync((topology, failure) -> {
                if (save.timedOut) throw VeiledOperationException.translated("error.veiled.map.acoustic_compilation_timeout");
                if (failure != null) throw new java.util.concurrent.CompletionException(failure);
                return topology;
            }, server).thenComposeAsync(topology -> {
                progress(workspace, save, net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.VALIDATING_MEDIA);
                return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP, () -> {
                    if (definition.panorama() != null) {
                        if (panoramas == null) throw new java.io.IOException("Panorama storage is unavailable");
                        panoramas.require(definition.panorama().contentDigest());
                    }
                    if (topology != null && !definition.paths().links().isEmpty()) {
                        var staged = topology.stagedNavigation();
                        if (staged != null) {
                            try {
                                save.pathPreview = staged.readPathPreview(() -> {
                                    if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                                });
                            } catch (java.io.IOException failure) {
                                net.methanium.veiled.Veiled.LOGGER.warn("Could not read compiled editor path preview for {}", definition.id(), failure);
                            }
                        }
                    }
                    return topology;
                });
            }, server).thenComposeAsync(topology -> {
                if (pendingSaves.get(id) != save) throw VeiledOperationException.translated("error.veiled.map.save_cancelled");
                requireSaveStillCurrent(request);
                if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) {
                    var staged = topology.stagedNavigation();
                    workspace.recordCompilationSuccess(request.documentRevision(), request.worldRevision(), topology.hasNavigationOutput(),
                        staged == null ? java.util.List.of() : staged.issues());
                }
                if (!metadataOnly) workspace.saveStage(EditorSaveState.FLUSHING);
                var commit = new MapRevisionCommitter.MetadataCommit(() -> {
                    workspace.saveStage(EditorSaveState.COMMITTING);
                    requireSaveStillCurrent(request);
                    progress(workspace, save, net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COMMITTING);
                }, () -> repository.persistDefinition(definition, kind == MapSaveTransaction.SaveKind.DRAFT),
                    receipt -> maps.acknowledgeCheckpoint(workspace.id(), receipt, save.savedState, request.worldRevision()));
                net.methanium.veiled.map.publication.PublicationProgress port = phase -> progress(workspace, save, phase);
                var result = metadataOnly ? revisionCommitter.commitMetadataAsync(definition, published, kind, commit, port)
                    : kind == MapSaveTransaction.SaveKind.PUBLISHED
                    ? revisionCommitter.commitPublishedAsync(runtime, definition, topology, commit, port)
                    : revisionCommitter.commitDraftAsync(runtime, definition, commit, port);
                if (!metadataOnly) workspace.saveStage(EditorSaveState.COPYING);
                return result.thenAcceptAsync(outcome -> {
                    save.outcome = outcome;
                    workspace.finishProgress(save.operation, outcome);
                    maps.publishProgress(workspace);
                    MapRevisionCommitter.requireComplete(outcome);
                }, server);
            }, server);
            var publicationIdentity = net.methanium.veiled.debug.performance.ObservedOperationIdentity.root();
            save.result = save.result.whenCompleteAsync((ignored, failure) -> {
                if (save.compilation.isDone() && !save.compilation.isCompletedExceptionally())
                    MapRevisionCommitter.discardStagedArtifacts(save.compilation.getNow(null));
                try {
                if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                    if (failure != null && net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure)
                            instanceof net.methanium.veiled.map.validation.MapCompilationException compilation) {
                        workspace.recordCompilationIssues(request.documentRevision(), request.worldRevision(), compilation);
                    }
                    long elapsed = System.nanoTime() - publicationStarted;
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
                        net.methanium.veiled.debug.performance.PerformanceStage.MAP_PUBLICATION, elapsed);
                    Throwable cause = net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure);
                    var outcome = cause == null ? net.methanium.veiled.debug.performance.StartupOutcome.COMPLETED
                        : cause instanceof java.util.concurrent.CancellationException ? net.methanium.veiled.debug.performance.StartupOutcome.CANCELLED
                        : cause instanceof java.util.concurrent.TimeoutException ? net.methanium.veiled.debug.performance.StartupOutcome.TIMED_OUT
                        : net.methanium.veiled.debug.performance.StartupOutcome.FAILED;
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.publicationFinished(
                        definition.id(), definition.revision(), publicationUnixMillis, elapsed, publicationIdentity, outcome);
                }
                pendingSaves.remove(id, save);
                if (save.outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.Unresolved
                        || save.outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.Committed committed
                            && committed.finalization() == net.methanium.veiled.map.publication.PublicationOutcome.Finalization.RECOVERY_REQUIRED
                        || save.outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted rejected
                            && rejected.finalization() == net.methanium.veiled.map.publication.PublicationOutcome.Finalization.RECOVERY_REQUIRED) {
                    save.retainedProgress = workspace.progress();
                    recoverySaves.put(workspace.mapId(), save);
                }
                if (save.outcome == null && failure != null) {
                    finishFailedProgress(workspace, save, definition, failure);
                }
                if (failure != null) workspace.saveStage(EditorSaveState.FAILED);
                try { workspace.endSave(); }
                finally { guard.close(); }
                if (failure == null && save.pathPreview != null && maps.workspace(id) == workspace
                        && workspace.document().draftRevision() == request.documentRevision()
                        && runtimes.worldRevision(runtime) == request.worldRevision()) {
                    workspace.installPathPreview(request.documentRevision(), request.worldRevision(), save.pathPreview,
                        worlds, retiredPreviews::add);
                    save.pathPreview = null;
                }
                if (save.pathPreview != null) {
                    retiredPreviews.add(save.pathPreview);
                    save.pathPreview = null;
                }
                maps.publishWorkspaceChanged(workspace);
                if (workspace.participants().isEmpty()) {
                    if (!recoverySaves.containsKey(workspace.mapId())) maps.forgetIdleWorkspace(workspace);
                    cleanup.defer(runtime);
                    return;
                }
                var attachment = maps.status(editor.getUUID());
                if (failure == null && exitAfterSave && attachment != null
                        && attachment.sessionId().equals(status.sessionId())
                        && server.getPlayerList().getPlayer(editor.getUUID()) == editor) {
                    try { cancel.accept(editor); }
                    catch (RuntimeException cleanup) {
                        var committed = VeiledOperationException.translated("error.veiled.map.checkpoint_committed_cleanup_failed");
                        committed.addSuppressed(cleanup);
                        throw committed;
                    }
                }
                } finally { guard.close(); }
            }, server);
            return save.result.copy();
        } catch (RuntimeException failure) {
            pendingSaves.remove(id, save);
            finishFailedProgress(workspace, save, definition, failure);
            if (net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure)
                    instanceof net.methanium.veiled.map.validation.MapCompilationException compilation) {
                workspace.recordCompilationIssues(request.documentRevision(), request.worldRevision(), compilation);
            }
            throw failure;
        }
        } catch (RuntimeException | Error failure) {
            workspace.endSave();
            maps.publishWorkspaceChanged(workspace);
            throw failure;
        }
    }

    void restoreRecovery(MapEditorWorkspace workspace) {
        var save = recoverySaves.get(workspace.mapId());
        if (save == null) return;
        workspace.restoreProgress(save.retainedProgress);
        maps.publishProgress(workspace);
        maps.publishWorkspaceChanged(workspace);
    }

    public CompletableFuture<Void> recover(ServerPlayer editor) {
        var workspace = maps.workspaceFor(editor.getUUID());
        workspace.requireEditable();
        var save = recoverySaves.get(workspace.mapId());
        if (save == null) throw VeiledOperationException.translated("error.veiled.map.publication_reconciliation_required");
        workspace.beginSave();
        try {
        maps.publishWorkspaceChanged(workspace);
        var result = revisionCommitter.recover(save.request.definition(), save.outcome).thenAcceptAsync(evidence -> {
            net.methanium.veiled.map.publication.PublicationOutcome outcome;
            if (evidence.receipt() != null) {
                maps.acknowledgeCheckpoint(workspace.id(), evidence.receipt(), save.savedState,
                    workspace.id().equals(save.request.workspaceId()) ? save.request.worldRevision() : -1);
                outcome = new net.methanium.veiled.map.publication.PublicationOutcome.Committed(evidence.receipt(),
                    net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE,
                    save.outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.Committed committed
                        ? committed.diagnostics() : java.util.List.of());
            } else {
                outcome = new net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted(save.request.definition(),
                    net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE,
                    save.outcome instanceof net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted rejected
                        ? rejected.failure() : new IllegalStateException("Publication was not committed"));
            }
            workspace.finishProgress(save.operation, outcome);
            maps.publishProgress(workspace);
            recoverySaves.remove(workspace.mapId(), save);
        }, server).whenCompleteAsync((ignored, failure) -> {
            pendingRecoveries.remove(workspace.id());
            workspace.endSave();
            maps.publishWorkspaceChanged(workspace);
            if (workspace.participants().isEmpty()) {
                if (!recoverySaves.containsKey(workspace.mapId())) maps.forgetIdleWorkspace(workspace);
                cleanup.defer(workspace.runtime());
            }
        }, server);
        pendingRecoveries.put(workspace.id(), result);
        if (result.isDone()) pendingRecoveries.remove(workspace.id(), result);
        return result.copy();
        } catch (RuntimeException | Error failure) {
            workspace.endSave();
            maps.publishWorkspaceChanged(workspace);
            throw failure;
        }
    }

    private void finishFailedProgress(MapEditorWorkspace workspace, PendingMapSave save, MapDefinition definition, Throwable failure) {
        workspace.finishProgress(save.operation, new net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted(
            definition, net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE, failure));
        maps.publishProgress(workspace);
    }

    private void progress(MapEditorWorkspace workspace, PendingMapSave save,
            net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase phase) {
        if (pendingSaves.get(workspace.id()) == save && workspace.progressPhase(save.operation, phase)) maps.publishProgress(workspace);
    }

    private void requireSaveStillCurrent(MapSaveRequest request) {
        var workspace = maps.workspace(request.workspaceId());
        if (workspace.document().draftRevision() != request.documentRevision()) {
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
        }
        if (runtimes.worldRevision(workspace.runtime()) != request.worldRevision()) {
            throw VeiledOperationException.translated("error.veiled.map.blocks_changed_save_again");
        }
    }

    boolean shutdown(ShutdownDeadline deadline) {
        checkpointDirtyWorkspaces();
        var recoveries = java.util.List.copyOf(pendingRecoveries.values());
        var saves = java.util.List.copyOf(pendingSaves.values());
        for (var save : saves) {
            if (save.compilation != null && !save.compilation.isDone()) {
                worlds.cancelPreparation(save.runtime);
            }
        }
        if (!deadline.await(server, () -> recoveries.stream().allMatch(CompletableFuture::isDone)
                && saves.stream().allMatch(save -> save.result.isDone()))) return false;

        for (var save : recoverySaves.values()) cleanup.defer(save.runtime);
        recoverySaves.clear();
        for (var editor : runtimes.snapshot().keySet()) {
            var workspace = maps.workspaceFor(editor);
            if (workspace != null) workspace.clearPathPreview();
        }
        return deadline.await(server, () -> {
            cleanRetiredPreviews();
            return retiredPreviews.isEmpty();
        });
    }

    boolean saving(RuntimeMap runtime) {
        return pendingSaves.values().stream().anyMatch(save -> save.runtime == runtime)
            || recoverySaves.values().stream().anyMatch(save -> save.runtime == runtime)
            || pendingRecoveries.keySet().stream().anyMatch(id -> maps.workspace(id).runtime() == runtime);
    }
}
