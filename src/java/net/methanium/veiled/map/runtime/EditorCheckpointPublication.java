package net.methanium.veiled.map.runtime;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Stage;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.EditorSaveState;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRequest;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.persistence.PublicationPlanner;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds;
import net.methanium.veiled.infrastructure.world.api.PublicationWorlds.SealedEditorWorld;
import net.methanium.veiled.map.persistence.SealedEditorSnapshot;

final class EditorCheckpointPublication {
    private static final long DRAFT_CHECKPOINT_INTERVAL_TICKS = 6_000;
    private final EditorRuntimeRegistry runtimes;
    private final MapRevisionCommitter revisionCommitter;
    private final MapRepository repository;
    private final MapAdministrationService maps;
    private final MinecraftServer server;
    private final Executor serverTasks;
    private final EditorInspectionWorlds worlds;
    private final EditorPublicationPreflight preflight;
    private final EditorCheckpointReceipts receipts;
    final DetachedEditorCheckpoints detached;
    private final PanoramaStore panoramas;
    private final EditorRuntimeCleanup cleanup;
    private final java.util.function.Consumer<ServerPlayer> cancel;

    EditorCheckpointPublication(MinecraftServer server, MapAdministrationService maps, MapRepository repository,
            EditorInspectionWorlds worlds, MapRevisionCommitter revisionCommitter, EditorRuntimeRegistry runtimes,
            PanoramaStore panoramas, EditorRuntimeCleanup cleanup, java.util.function.Consumer<ServerPlayer> cancel,
            Executor serverTasks) {
        this.server = server;
        this.serverTasks = serverTasks;
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
        this.revisionCommitter = revisionCommitter;
        this.runtimes = runtimes;
        preflight = new EditorPublicationPreflight(server, maps, repository, revisionCommitter, worlds, runtimes, serverTasks);
        this.panoramas = panoramas;
        this.cleanup = cleanup;
        this.cancel = cancel;
        detached = new DetachedEditorCheckpoints(runtimes, this::operationInFlight, this::continueDetachedCheckpoint, System::nanoTime);
        receipts = new EditorCheckpointReceipts(maps, repository, revisionCommitter, serverTasks, this::retireIfIdle,
            this::releaseCheckpointIfSaved);
    }

    private final Map<UUID, EditorPublicationOperation> pendingSaves = new HashMap<>();
    private record CheckpointFingerprint(long documentRevision, long worldRevision) {}
    private final Map<UUID, CheckpointFingerprint> blockedCheckpoints = new HashMap<>();

    private boolean closing;


    public boolean hasPendingSave(UUID editor) {
        var workspace = maps.workspaceFor(editor);
        return workspace != null && (pendingSaves.containsKey(workspace.id()) || receipts.recovering(workspace.id()) || preflight.saving(workspace.runtime()));
    }

    public java.util.List<String> saveDiagnostics() {
        var admitted = pendingSaves.values().stream().map(save -> {
            var request = save.request;
            var key = net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.publication(save.runtime.runtimeId(),
                 request.capture().documentRevision(), request.capture().contentRevision());
            var progress = worlds.editorAcousticProgress(key);
            return "map save=" + request.definition().id() + ", stage=" + maps.workspace(request.capture().workspaceId()).saveState()
                + ", document revision=" + request.capture().documentRevision() + ", world revision=" + request.capture().contentRevision()
                + ", initiated by=" + save.initiatorName
                + ", elapsed ms=" + maps.workspace(request.capture().workspaceId()).saveStageElapsedNanos() / 1_000_000
                + ", progress=" + progress.map(Object::toString).orElse("finishing");
        });
        return java.util.stream.Stream.concat(java.util.stream.Stream.concat(admitted, detached.diagnostics()),
            cleanup.pathPreviewRetirements().map(Object::toString)).toList();
    }

    void tick() {
        detached.advance();
        cleanup.advancePathPreviewRetirements();
        if (!closing && server.getTickCount() % DRAFT_CHECKPOINT_INTERVAL_TICKS == 0) checkpointDirtyWorkspaces();
        for (var save : java.util.List.copyOf(pendingSaves.values())) {
            if (save.compilation != null && !save.compilation.isDone()) {
                var workspace = maps.workspace(save.request.capture().workspaceId());
                var key = net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.publication(save.runtime.runtimeId(),
                    save.request.capture().documentRevision(), save.request.capture().contentRevision());
                worlds.editorAcousticProgress(key).ifPresent(progress -> {
                    var phase = switch (progress.stage()) {
                        case LOADING_CHUNKS -> EditorSaveProgress.Phase.PREPARING;
                        case BUILDING_ROOMS -> EditorSaveProgress.Phase.COMPILING;
                        default -> EditorSaveProgress.Phase.CAPTURING;
                    };
                    if (phase != EditorSaveProgress.Phase.COMPILING || workspace.progress().phase() != phase
                            || server.getTickCount() % 10 == 0) progress(workspace, save, phase);
                    if (save.sealedSnapshot == null) workspace.saveStage(switch (progress.stage()) {
                    case LOADING_CHUNKS -> EditorSaveState.PREPARING;
                    case BUILDING_ROOMS -> EditorSaveState.COMPILING;
                    default -> EditorSaveState.CAPTURING;
                    });
                    boolean chunkLoad = progress.stage() == net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.LOADING_CHUNKS;
                    boolean capture = progress.stage() == net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage.SCANNING_ACOUSTICS;
                    if (!chunkLoad && !capture) return;
                    long now = System.nanoTime();
                    if (save.lastPreparationStage != progress.stage() || progress.completed() > save.completedUnits
                            || progress.waitingForResources()) {
                        save.lastPreparationStage = progress.stage();
                        save.completedUnits = progress.completed();
                        save.lastProgressNanos = now;
                    }
                    var timeouts = worlds.preparationTimeouts();
                    long stall = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(chunkLoad
                        ? timeouts.chunkLoadMillis() : timeouts.acousticMillis());
                    if (!save.timedOut && now - save.lastProgressNanos > stall) {
                        save.timedOut = true;
                        worlds.cancelPreparation(save.runtime);
                    }
                });
            }
        }
    }

    private void checkpointDirtyWorkspaces() {
        var checked = new java.util.HashSet<UUID>();
        for (RuntimeMap runtime : runtimes.snapshot().values()) {
            UUID workspaceId = runtimes.workspaceId(runtime);
            if (!checked.add(workspaceId) || pendingSaves.containsKey(workspaceId) || receipts.recovering(workspaceId)) continue;
            MapEditorWorkspace workspace;
            try { workspace = maps.workspace(workspaceId); }
            catch (RuntimeException missing) { continue; }
            if (workspace.state() != MapEditorWorkspace.State.READY || receipts.requiresRecovery(workspace.mapId())
                    || preflight.saving(runtime)) continue;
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
        saveAndExitPrepared(editor, maps.prepareDraftSave(editor));
    }

    public CompletableFuture<Void> checkpoint(ServerPlayer editor, MapDefinition definition) {
        return publish(editor, definition, false);
    }

    public CompletableFuture<Void> checkpointDraft(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.DRAFT, false, false);
    }

    public CompletableFuture<Void> checkpointDraftAndExit(ServerPlayer editor, MapDefinition definition) {
        return beginSave(editor, definition, MapSaveTransaction.SaveKind.DRAFT, true, false);
    }

    public CompletableFuture<Void> saveAndExitPrepared(ServerPlayer editor, MapDefinition definition) {
        return publish(editor, definition, true);
    }

    private CompletableFuture<Void> publish(ServerPlayer editor, MapDefinition definition, boolean exitAfterSave) {
        if (repository.pathSourceHead(definition.id()).isEmpty()) {
            return beginSave(editor, definition, MapSaveTransaction.SaveKind.PUBLISHED, exitAfterSave, false);
        }
        var workspace = maps.workspaceFor(editor.getUUID());
        requireSaveAdmission(workspace);
        UUID operation = UUID.randomUUID();
        var kind = MapSaveTransaction.SaveKind.PUBLISHED;
        return preflight.publishAfterDestinationCheck(editor, workspace, definition, operation,
            () -> checkpointDraft(editor, definition), checkpointed -> {
                if (!checkpointed) return beginSave(editor, definition, kind, exitAfterSave, false, operation);
                requireSaveAdmission(workspace);
                preflight.beginProgress(workspace, operation, kind, false);
                return beginSave(editor, maps.prepareDraftSave(editor), kind, exitAfterSave, false, operation);
            });
    }

    private CompletableFuture<Void> beginSave(ServerPlayer editor, MapDefinition proposed, MapSaveTransaction.SaveKind kind, boolean exitAfterSave, boolean automatic) {
        return beginSave(editor, proposed, kind, exitAfterSave, automatic, UUID.randomUUID());
    }

    private CompletableFuture<Void> beginSave(ServerPlayer editor, MapDefinition proposed, MapSaveTransaction.SaveKind kind,
            boolean exitAfterSave, boolean automatic, UUID operation) {
        long publicationStarted = System.nanoTime(), publicationUnixMillis = System.currentTimeMillis();
        if (closing) throw new IllegalStateException("Editor publication is shutting down");
        var workspace = maps.workspaceFor(editor.getUUID());
        requireSaveAdmission(workspace);
        var actor = new MapEditorWorkspace.Actor(editor.getUUID(), editor.getGameProfile().name());
        var attachment = exitAfterSave ? maps.status(editor.getUUID()).sessionId() : null;
        if (kind == MapSaveTransaction.SaveKind.PUBLISHED && workspace.document().draft().cartography() != proposed.cartography())
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
        var guard = EditorSaveGuard.acquire(workspace);
        try {
            preflight.beginProgress(workspace, operation, kind, automatic);
            return preflight.begin(proposed, kind, workspace, operation,
                failure -> abortSave(workspace, guard, operation, proposed, failure),
                capture -> beginGuardedSave(editor, actor, attachment, proposed, kind, operation,
                    publicationStarted, publicationUnixMillis, workspace, guard, capture));
        } catch (RuntimeException | Error failure) {
            abortSave(workspace, guard, operation, proposed, failure);
            throw failure;
        }
    }

    private CompletableFuture<Void> continueDetachedCheckpoint(DetachedEditorCheckpoints.Checkpoint retained) {
        var workspace = retained.workspace;
        if (receipts.requiresRecovery(workspace.mapId())) return receipts.recover(workspace);
        var definition = maps.prepareDraftSave(workspace);
        requireSaveAdmission(workspace);
        var guard = EditorSaveGuard.acquire(workspace);
        var operation = UUID.randomUUID();
        var kind = MapSaveTransaction.SaveKind.DRAFT;
        try {
            preflight.beginProgress(workspace, operation, kind, true);
            return beginGuardedSave(null, retained.actor, null, definition, kind, operation,
                System.nanoTime(), System.currentTimeMillis(), workspace, guard, null);
        } catch (RuntimeException | Error failure) {
            abortSave(workspace, guard, operation, definition, failure);
            throw failure;
        }
    }

    private void requireSaveAdmission(MapEditorWorkspace workspace) {
        workspace.requireEditable();
        if (receipts.recovering(workspace.id()) || pendingSaves.values().stream()
                .anyMatch(save -> save.request.definition().id().equals(workspace.mapId())))
            throw VeiledOperationException.translated("error.veiled.map.workspace_saving");
        if (receipts.requiresRecovery(workspace.mapId()))
            throw VeiledOperationException.translated("error.veiled.map.publication_reconciliation_required");
    }

    private void abortSave(MapEditorWorkspace workspace, EditorSaveGuard guard, UUID operation, MapDefinition definition, Throwable failure) {
        try (guard) {
            preflight.failProgress(workspace, operation, definition, failure);
        } catch (RuntimeException | Error cleanup) {
            if (failure != cleanup) failure.addSuppressed(cleanup);
        }
        try {
            if (!retireIfIdle(workspace)) maps.publishWorkspaceChanged(workspace);
        } catch (RuntimeException | Error cleanup) {
            if (failure != cleanup) failure.addSuppressed(cleanup);
        }
    }

    private boolean retireIfIdle(MapEditorWorkspace workspace) {
        if (!workspace.participants().isEmpty() || workspace.retainedForCheckpoint()
                || receipts.requiresRecovery(workspace.mapId())) return false;
        maps.forgetIdleWorkspace(workspace);
        cleanup.defer(workspace.runtime());
        return true;
    }

    private CompletableFuture<Void> beginGuardedSave(ServerPlayer editor, MapEditorWorkspace.Actor actor,
            UUID attachmentId, MapDefinition proposed, MapSaveTransaction.SaveKind kind, UUID operation, long publicationStarted, long publicationUnixMillis,
            MapEditorWorkspace workspace, EditorSaveGuard guard, EditorPublicationPreflight.Capture preflightCapture) {
        var reusePlan = preflightCapture == null ? null : preflightCapture.reuse();
        var capturedWorld = preflightCapture == null ? null : preflightCapture.rebuildWorld();
        maps.publishWorkspaceChanged(workspace);
        UUID id = workspace.id();
        RuntimeMap runtime = workspace.runtime();
        var document = workspace.document();
        long worldRevision = runtimes.worldRevision(runtime);
        var previous = repository.getEditable(proposed.id());
        var expectedDraftSource = repository.pathSourceHead(proposed.id()).orElse(null);
        var published = repository.get(proposed.id());
        boolean immutable = kind == MapSaveTransaction.SaveKind.PUBLISHED && repository.usesWritableSource(proposed.id());
        var captureGuard = immutable && attachmentId == null ? guard : null;
        boolean metadataOnly = (reusePlan != null && !reusePlan.rebuildsNavigation()) || !immutable && workspace.document().persisted() && previous != null
            && previous.revision() == workspace.document().baseMapRevision()
            && proposed.revision() > previous.revision()
            && runtimes.contentEvidence(runtime) == EditorContentEvidence.TRACKED
            && !workspace.hasWorldChanges(worldRevision) && proposed.sameGeometryAs(previous)
            && (kind == MapSaveTransaction.SaveKind.DRAFT || published != null
                && previous.artifactRevision() == published.artifactRevision()
                && proposed.sameGeometryAs(published) && worlds.hasCompiledAcoustics(published)
                && revisionCommitter.hasReadableNavigation(published));
        var definition = reusePlan != null ? reusePlan.definition()
            : proposed.withArtifactRevision(metadataOnly ? previous.artifactRevision() : proposed.revision());
        var capture = new EditorCaptureIdentity(id, runtime.runtimeId(), document.draftRevision(), worldRevision,
            runtimes.geometryRevision(runtime), document.cartographyRevision(), document.pathSourceRevision());
        var request = new MapSaveRequest(capture, actor.id(), definition, kind);
        var save = new EditorPublicationOperation(request, runtime, expectedDraftSource, document.baseMapRevision(),
            document.snapshot(), operation, actor.name(), captureGuard != null);
        pendingSaves.put(id, save);
        try {
            try (var span = save.trace.enter(Stage.ACCEPTED, 0)) {
                span.complete(1, 0);
            }
            var compiled = kind == MapSaveTransaction.SaveKind.PUBLISHED
                ? preflight.validate(workspace, save, () -> requireSaveStillCurrent(save)).thenCompose(ignored ->
                    startCompilation(workspace, save, metadataOnly, immutable, reusePlan, capturedWorld, captureGuard))
                : startCompilation(workspace, save, metadataOnly, immutable, reusePlan, capturedWorld, captureGuard);
            save.result = compiled.handleAsync((topology, failure) -> {
                if (save.timedOut) throw VeiledOperationException.translated("error.veiled.map.acoustic_compilation_timeout");
                if (failure != null) throw new java.util.concurrent.CompletionException(failure);
                return topology;
            }, serverTasks).thenComposeAsync(topology -> {
                progress(workspace, save, net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.VALIDATING_MEDIA);
                long queued = save.trace.now();
                return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP, () -> {
                    try (var span = save.trace.enter(Stage.MEDIA_VALIDATION, queued, Stage.COMPILE_ADOPTION)) {
                        if (definition.panorama() != null) {
                            if (panoramas == null) throw new java.io.IOException("Panorama storage is unavailable");
                            panoramas.require(definition.panorama().contentDigest());
                        }
                        if (topology != null) {
                            var staged = topology.stagedNavigation().orElse(null);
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
                        span.complete(1, 0);
                        return topology;
                    }
                });
            }, serverTasks).thenComposeAsync(topology -> {
                requireNativeCaptureAdmission(save);
                requireSaveStillCurrent(save);
                if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly && captureStillCurrent(workspace, save)) {
                    var staged = topology.stagedNavigation().orElse(null);
                    workspace.recordCompilationSuccess(request.capture().documentRevision(), request.capture().contentRevision(), topology.hasNavigationOutput(),
                        staged == null ? java.util.List.of() : staged.issues(), topology.opticalReport());
                }
                if (!metadataOnly && save.sealedSnapshot == null) workspace.saveStage(EditorSaveState.FLUSHING);
                var commit = new MapRevisionCommitter.MetadataCommit(() -> {
                    if (save.sealedSnapshot == null) workspace.saveStage(EditorSaveState.COMMITTING);
                    requireSaveStillCurrent(save);
                    progress(workspace, save, net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COMMITTING);
                }, journal -> kind == MapSaveTransaction.SaveKind.DRAFT
                    ? repository.persistEditorDraft(definition, save.draftSource, save.operation, request.initiatedBy(),
                        save.cancellation, journal)
                    : repository.persistDefinition(definition, false),
                    receipt -> receipts.adopt(workspace, save, receipt));
                net.methanium.veiled.map.publication.PublicationProgress port = phase -> progress(workspace, save, phase);
                var result = save.sealedSnapshot != null
                    ? revisionCommitter.commitSealedAsync(save.sealedSnapshot, topology, commit, port, save.trace)
                    : save.immutablePublication != null
                    ? revisionCommitter.commitImmutableAsync(runtime, save.immutablePublication, topology, commit, port, save.trace)
                    : metadataOnly ? revisionCommitter.commitMetadataAsync(definition, published, kind, commit, port, save.trace)
                    : kind == MapSaveTransaction.SaveKind.PUBLISHED
                    ? revisionCommitter.commitPublishedAsync(runtime, definition, topology, commit, port, save.trace)
                    : revisionCommitter.commitDraftAsync(runtime, definition, commit, port, save.trace);
                if (!metadataOnly && save.sealedSnapshot == null) workspace.saveStage(EditorSaveState.COPYING);
                return result.thenAcceptAsync(outcome -> {
                    finishCommit(workspace, save, outcome);
                    MapRevisionCommitter.requireComplete(outcome);
                }, serverTasks);
            }, serverTasks).exceptionallyComposeAsync(failure -> {
                if (save.immutablePublication == null || save.outcome != null) return CompletableFuture.failedFuture(failure);
                return revisionCommitter.abortImmutableAsync(save.immutablePublication, failure).thenCompose(outcome -> {
                    finishCommit(workspace, save, outcome);
                    return CompletableFuture.failedFuture(failure);
                });
            }, serverTasks);
            var publicationIdentity = net.methanium.veiled.debug.performance.ObservedOperationIdentity.root(save.operation);
            save.result = save.result.whenCompleteAsync((ignored, failure) -> {
                pendingSaves.remove(id, save);
                try (guard) {
                    if (save.compilation != null && save.compilation.isDone() && !save.compilation.isCompletedExceptionally()) {
                        var products = save.compilation.getNow(null);
                        if (products != null) products.discard();
                    }
                    Throwable cause = net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure);
                    var outcome = cause == null ? net.methanium.veiled.debug.performance.StartupOutcome.COMPLETED
                        : save.timedOut || cause instanceof java.util.concurrent.TimeoutException ? net.methanium.veiled.debug.performance.StartupOutcome.TIMED_OUT
                        : cause instanceof java.util.concurrent.CancellationException ? net.methanium.veiled.debug.performance.StartupOutcome.CANCELLED
                        : net.methanium.veiled.debug.performance.StartupOutcome.FAILED;
                    if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                        if (cause instanceof net.methanium.veiled.map.validation.MapCompilationException compilation
                                && captureStillCurrent(workspace, save)) {
                            workspace.recordCompilationIssues(request.capture().documentRevision(), request.capture().contentRevision(), compilation);
                        }
                        long elapsed = System.nanoTime() - publicationStarted;
                        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
                            net.methanium.veiled.debug.performance.PerformanceStage.MAP_PUBLICATION, elapsed);
                        net.methanium.veiled.debug.performance.PerformanceRegistry.shared.publicationFinished(
                            definition.id(), definition.revision(), publicationUnixMillis, elapsed, publicationIdentity, outcome);
                    }
                    save.trace.finish(outcome);
                    if (save.reconciliationRequired()) {
                        receipts.retain(workspace, save);
                    }
                    if (save.outcome == null && failure != null) {
                        preflight.failProgress(workspace, save.operation, definition, failure);
                    }
                    if (failure != null && save.sealedSnapshot == null) workspace.saveStage(EditorSaveState.FAILED);
                }
                if (save.sealedSnapshot != null) {
                    var snapshot = save.sealedSnapshot;
                    if (snapshot.world() != null && snapshot.world() != capturedWorld) snapshot.world().retire();
                    if (!save.reconciliationRequired()) receipts.releaseSnapshotCartography(workspace, save);
                    workspace.releasePublicationRetention();
                }
                if (failure == null && save.pathPreview != null && captureStillCurrent(workspace, save)) {
                    workspace.installPathPreview(request.capture(),
                        save.immutablePublication == null ? -1L : save.immutablePublication.intent().source().ordinal(), save.pathPreview,
                        worlds, serverTasks, cleanup::retirePathPreview);
                    save.pathPreview = null;
                }
                if (save.pathPreview != null) {
                    cleanup.retirePathPreview(save.pathPreview, CompletableFuture.completedFuture(null));
                    save.pathPreview = null;
                }
                if (failure == null && !save.reconciliationRequired()) releaseCheckpointIfSaved(workspace, save);
                maps.publishWorkspaceChanged(workspace);
                if (retireIfIdle(workspace)) return;
                if (failure == null && attachmentId != null && workspace.participants().stream()
                        .anyMatch(session -> session.sessionId().equals(attachmentId))
                        && server.getPlayerList().getPlayer(actor.id()) == editor) {
                    try { cancel.accept(editor); }
                    catch (RuntimeException cleanup) {
                        var committed = VeiledOperationException.translated("error.veiled.map.checkpoint_committed_cleanup_failed");
                        committed.addSuppressed(cleanup);
                        throw committed;
                    }
                }
            }, serverTasks);
            return save.result.copy();
        } catch (RuntimeException | Error failure) {
            pendingSaves.remove(id, save);
            try {
                save.trace.finish(net.methanium.veiled.debug.performance.StartupOutcome.FAILED);
                preflight.failProgress(workspace, save.operation, definition, failure);
                if (net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure)
                        instanceof net.methanium.veiled.map.validation.MapCompilationException compilation) {
                    workspace.recordCompilationIssues(request.capture().documentRevision(), request.capture().contentRevision(), compilation);
                }
            } catch (RuntimeException | Error cleanup) {
                if (failure != cleanup) failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private CompletableFuture<MapCompilationResult> startCompilation(MapEditorWorkspace workspace, EditorPublicationOperation save, boolean metadataOnly,
            boolean immutable, PublicationPlanner.Plan reusePlan, SealedEditorWorld capturedWorld, EditorSaveGuard captureGuard) {
        var request = save.request;
        var definition = request.definition();
        if (metadataOnly) workspace.saveStage(EditorSaveState.COMMITTING);
        if (immutable) {
            var worldSnapshot = PublicationReceiptBinding.digest(save.runtime.runtimeId(), Long.toString(request.capture().contentRevision()));
            save.compilation = preflight.admitPublication(definition, save.operation, request.initiatedBy(), worldSnapshot, reusePlan, save.cancellation)
                .thenComposeAsync(publication -> {
                save.immutablePublication = publication;
                requireNativeCaptureAdmission(save);
                requireSaveStillCurrent(save);
                if (!publication.requiresCompilation()) {
                    if (captureGuard != null) sealSnapshot(workspace, save, captureGuard, null);
                    return CompletableFuture.completedFuture(null);
                }
                var source = publication.intent().source();
                var navigation = new NavigationCompileSource(source, () -> repository.pinPathSource(source), false,
                    publication.hasAuthoredPaths());
                return compile(save, navigation, captureGuard == null && capturedWorld == null ? null : () -> {
                    requireSaveStillCurrent(save);
                    if (publication.reusesArtifacts() || capturedWorld != null) {
                        sealSnapshot(workspace, save, captureGuard, capturedWorld);
                        return CompletableFuture.completedFuture(null);
                    }
                    workspace.saveStage(EditorSaveState.COPYING);
                    return revisionCommitter.captureEditorWorld(save.runtime, definition,
                        phase -> progress(workspace, save, phase), save.cancellation)
                        .thenAcceptAsync(world -> {
                            try {
                                sealSnapshot(workspace, save, captureGuard, world);
                            } finally {
                                if (save.sealedSnapshot == null) world.retire();
                            }
                        }, serverTasks);
                });
            }, serverTasks);
        } else {
            save.compilation = metadataOnly || request.kind() == MapSaveTransaction.SaveKind.DRAFT
                ? CompletableFuture.completedFuture(null) : compile(save, null, null);
        }
        return save.compilation;
    }

    private void sealSnapshot(MapEditorWorkspace workspace, EditorPublicationOperation save, EditorSaveGuard guard,
            SealedEditorWorld world) {
        requireNativeCaptureAdmission(save);
        requireSaveStillCurrent(save);
        var document = workspace.document();
        save.sealedSnapshot = new SealedEditorSnapshot(save.request, save.savedState, save.immutablePublication,
            document.retainCartographyBacking(), world);
        workspace.retainForPublication();
        if (guard != null) guard.close();
        progress(workspace, save, EditorSaveProgress.Phase.SNAPSHOT_SEALED);
        maps.publishWorkspaceChanged(workspace);
    }

    void restoreRecovery(MapEditorWorkspace workspace) {
        receipts.restoreRecovery(workspace);
    }

    public CompletableFuture<Void> recover(ServerPlayer editor) {
        return receipts.recover(maps.workspaceFor(editor.getUUID()));
    }

    private boolean captureStillCurrent(MapEditorWorkspace workspace, EditorPublicationOperation save) {
        return maps.workspace(workspace.mapId()) == workspace && save.matchesDocument(workspace)
            && runtimes.worldRevision(workspace.runtime()) == save.request.capture().contentRevision()
            && runtimes.geometryRevision(workspace.runtime()) == save.request.capture().geometryRevision()
            && capturedPathSourceStillCurrent(save);
    }

    private void releaseCheckpointIfSaved(MapEditorWorkspace workspace, EditorPublicationOperation save) {
        if (save.baselineAdopted && save.matchesDocument(workspace)
                && !workspace.hasUnsavedChanges(runtimes.worldRevision(workspace.runtime())))
            detached.release(workspace);
    }

    private CompletableFuture<MapCompilationResult> compile(EditorPublicationOperation save, NavigationCompileSource source,
            java.util.function.Supplier<CompletableFuture<Void>> sealEditor) {
        var request = save.request;
        var key = net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.publication(
            save.runtime.runtimeId(), request.capture().documentRevision(), request.capture().contentRevision());
        if (save.immutablePublication != null && save.immutablePublication.reusesArtifacts()) {
            return worlds.compileEditorNavigation(save.runtime, save.immutablePublication.compilationDefinition(), key,
                save.trace, source, sealEditor, save.immutablePublication::openRetainedAcoustics);
        }
        return sealEditor == null
            ? worlds.compileEditorAcoustics(save.runtime, request.definition(), key, save.trace, source)
            : worlds.compileEditorAcoustics(save.runtime, request.definition(), key, save.trace, source, sealEditor);
    }

    private void finishCommit(MapEditorWorkspace workspace, EditorPublicationOperation save, net.methanium.veiled.map.publication.PublicationOutcome outcome) {
        save.outcome = outcome;
        workspace.finishProgress(save.operation, outcome);
        maps.publishProgress(workspace);
    }

    private void progress(MapEditorWorkspace workspace, EditorPublicationOperation save, EditorSaveProgress.Phase phase) {
        EditorSaveProgress.Units compilation = null;
        if (phase == EditorSaveProgress.Phase.COMPILING) {
            var counts = save.trace.compilationProgress();
            if (counts.total() > 0) compilation = new EditorSaveProgress.Units(counts.completed(), counts.total());
        }
        if (pendingSaves.get(workspace.id()) == save && workspace.progressPhase(save.operation, phase, compilation))
            maps.publishProgress(workspace);
    }

    private boolean capturedPathSourceStillCurrent(EditorPublicationOperation save) {
        var publication = save.immutablePublication;
        return publication == null || repository.pathSourceHead(save.request.definition().id())
            .filter(publication.intent().source()::equals).isPresent();
    }

    private void requireNativeCaptureAdmission(EditorPublicationOperation save) {
        if (closing && save.releaseAfterCapture && save.sealedSnapshot == null)
            throw new java.util.concurrent.CancellationException("Editor publication is shutting down");
    }

    private void requireSaveStillCurrent(EditorPublicationOperation save) {
        var request = save.request;
        if (pendingSaves.get(request.capture().workspaceId()) != save) throw VeiledOperationException.translated("error.veiled.map.save_cancelled");
        if (save.sealedSnapshot != null) return;
        if (!capturedPathSourceStillCurrent(save))
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");

        var workspace = maps.workspace(request.capture().workspaceId());
        if (!save.matchesLineage(workspace) || !save.matchesDocument(workspace)) {
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
        }
        if (runtimes.worldRevision(workspace.runtime()) != request.capture().contentRevision()
                || runtimes.geometryRevision(workspace.runtime()) != request.capture().geometryRevision()) {
            throw VeiledOperationException.translated("error.veiled.map.blocks_changed_save_again");
        }
    }

    boolean shutdown(ShutdownDeadline deadline) {
        closing = true;
        detached.beginShutdown();
        preflight.beginShutdown();
        for (var save : List.copyOf(pendingSaves.values())) {
            if (save.terrainValidation != null) save.terrainValidation.cancel(false);
            save.cancelUnsealedCapture(worlds::cancelPreparation);
        }
        if (!cleanup.awaitRetirement(deadline, () -> {
            detached.advance();
            return detached.isSettled() && pendingSaves.isEmpty() && preflight.settled() && receipts.settled();
        })) return false;

        for (var editor : runtimes.snapshot().keySet()) {
            var workspace = maps.workspaceFor(editor);
            if (workspace != null) workspace.clearPathPreview();
        }
        return cleanup.drainPathPreviewRetirements(deadline);
    }

    boolean releaseBlocked(RuntimeMap runtime) {
        return operationInFlight(runtime) || detached.owns(runtime)
            || receipts.retains(runtime);
    }

    private boolean operationInFlight(RuntimeMap runtime) {
        return preflight.saving(runtime) || pendingSaves.values().stream().anyMatch(save -> save.runtime == runtime)
            || receipts.recovering(runtime);
    }
}
