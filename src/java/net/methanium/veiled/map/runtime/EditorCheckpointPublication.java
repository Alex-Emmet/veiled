package net.methanium.veiled.map.runtime;

import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Stage;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.server.lifecycle.ShutdownDeadline;

import net.methanium.veiled.server.runtime.*;

import net.methanium.veiled.map.authoring.EditorSaveState;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.ImmutableMapPublication;
import net.methanium.veiled.map.persistence.LegacyPathProjection;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapRevisionCommitter;
import net.methanium.veiled.map.persistence.MapSaveRequest;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.PanoramaStore;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;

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
        final long cartographyRevision;
        CompletableFuture<MapCompilationResult> compilation;
        CompletableFuture<Void> result;
        final UUID operation = UUID.randomUUID();
        final PreparationTrace trace = new PreparationTrace(operation);
        net.methanium.veiled.map.publication.PublicationOutcome outcome;
        boolean cancelBeforeCompilation;
        boolean timedOut;
        long lastProgressNanos = System.nanoTime();
        long completedUnits;
        net.methanium.veiled.infrastructure.world.preparation.MatchPreparationStage lastPreparationStage;
        net.methanium.veiled.map.authoring.MapDraftState savedState;
        volatile net.methanium.veiled.infrastructure.navigation.storage.PathPreviewStore pathPreview;
        net.methanium.veiled.map.authoring.progress.EditorSaveProgress retainedProgress;
        ImmutableMapPublication immutablePublication;

        PendingMapSave(MapSaveRequest request, RuntimeMap runtime, long cartographyRevision) {
            this.request = request;
            this.runtime = runtime;
            this.cartographyRevision = cartographyRevision;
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
        var previous = repository.getEditable(definition.id());
        var workspace = maps.workspaceFor(editor.getUUID());
        long documentRevision = workspace.document().draftRevision();
        long baseRevision = workspace.document().baseMapRevision();
        return worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.MAP_EDITOR_VALIDATE,
            () -> previous == null || !LegacySourceReader.destinations(previous).equals(LegacySourceReader.destinations(definition)))
            .thenComposeAsync(checkpoint -> {
                requirePublicationAttachment(editor, workspace, documentRevision, baseRevision);
                if (!checkpoint) return beginSave(editor, definition, MapSaveTransaction.SaveKind.PUBLISHED, exitAfterSave, false);
                return checkpointDraft(editor, definition).thenComposeAsync(ignored -> {
                    requirePublicationAttachment(editor, workspace, documentRevision, definition.revision());
                    return beginSave(editor, maps.prepareSave(editor), MapSaveTransaction.SaveKind.PUBLISHED, exitAfterSave, false);
                }, server);
            }, server);
    }

    private void requirePublicationAttachment(ServerPlayer editor, MapEditorWorkspace workspace,
            long documentRevision, long baseRevision) {
        if (server.getPlayerList().getPlayer(editor.getUUID()) != editor || maps.workspaceFor(editor.getUUID()) != workspace
                || workspace.document().draftRevision() != documentRevision || workspace.document().baseMapRevision() != baseRevision) {
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
        }
    }

    private CompletableFuture<Void> beginSave(ServerPlayer editor, MapDefinition proposed, MapSaveTransaction.SaveKind kind, boolean exitAfterSave, boolean automatic) {
        long publicationStarted = System.nanoTime(), publicationUnixMillis = System.currentTimeMillis();
        var workspace = maps.workspaceFor(editor.getUUID());
        workspace.requireEditable();
        if (recoverySaves.containsKey(workspace.mapId())) throw VeiledOperationException.translated("error.veiled.map.publication_reconciliation_required");
        if (kind == MapSaveTransaction.SaveKind.PUBLISHED && workspace.document().draft().cartography() != proposed.cartography())
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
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
        var expectedDraftSource = repository.pathSourceHead(proposed.id()).orElse(null);
        var published = repository.get(proposed.id());
        boolean immutable = kind == MapSaveTransaction.SaveKind.PUBLISHED && repository.usesWritableSource(proposed.id());
        boolean metadataOnly = !immutable && workspace.document().persisted() && previous != null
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
        var save = new PendingMapSave(request, runtime, status.cartographyRevision());
        save.savedState = workspace.document().snapshot();
        pendingSaves.put(id, save);
        try (var span = save.trace.enter(Stage.ACCEPTED, 0)) {
            span.complete(1, 0);
        }
        workspace.beginProgress(save.operation,
            kind == MapSaveTransaction.SaveKind.DRAFT ? net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Purpose.DRAFT
                : net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Purpose.PUBLISH,
            automatic ? net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Origin.AUTOMATIC_CHECKPOINT
                : net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Origin.USER);
        maps.publishProgress(workspace);
        try {
            var book = definition.cartography();
            var compiled = kind == MapSaveTransaction.SaveKind.PUBLISHED && book != null
                ? worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.MAP_EDITOR_VALIDATE,
                    () -> new CartographyValidator().validate(book)).thenComposeAsync(report -> {
                        if (save.cancelBeforeCompilation) throw new java.util.concurrent.CancellationException();
                        requireSaveStillCurrent(save);
                        maps.requireValidPublication(request.initiatedBy(), workspace, definition, report);
                        return startCompilation(workspace, save, metadataOnly, immutable);
                    }, server)
                : startCompilation(workspace, save, metadataOnly, immutable);
            save.result = compiled.handleAsync((topology, failure) -> {
                if (save.timedOut) throw VeiledOperationException.translated("error.veiled.map.acoustic_compilation_timeout");
                if (failure != null) throw new java.util.concurrent.CompletionException(failure);
                return topology;
            }, server).thenComposeAsync(topology -> {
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
            }, server).thenComposeAsync(topology -> {
                requireSaveStillCurrent(save);
                if (kind == MapSaveTransaction.SaveKind.PUBLISHED && !metadataOnly) {
                    var staged = topology.stagedNavigation().orElse(null);
                    workspace.recordCompilationSuccess(request.documentRevision(), request.worldRevision(), topology.hasNavigationOutput(),
                        staged == null ? java.util.List.of() : staged.issues());
                }
                if (!metadataOnly) workspace.saveStage(EditorSaveState.FLUSHING);
                var commit = new MapRevisionCommitter.MetadataCommit(() -> {
                    workspace.saveStage(EditorSaveState.COMMITTING);
                    requireSaveStillCurrent(save);
                    progress(workspace, save, net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.COMMITTING);
                }, () -> kind == MapSaveTransaction.SaveKind.DRAFT
                    ? repository.persistEditorDraft(definition, previous, expectedDraftSource, save.operation, request.initiatedBy())
                    : repository.persistDefinition(definition, false),
                    receipt -> maps.acknowledgeCheckpoint(workspace.id(), receipt, save.savedState, request.worldRevision()));
                net.methanium.veiled.map.publication.PublicationProgress port = phase -> progress(workspace, save, phase);
                var result = save.immutablePublication != null
                    ? revisionCommitter.commitImmutableAsync(runtime, save.immutablePublication, topology, commit, port, save.trace)
                    : metadataOnly ? revisionCommitter.commitMetadataAsync(definition, published, kind, commit, port, save.trace)
                    : kind == MapSaveTransaction.SaveKind.PUBLISHED
                    ? revisionCommitter.commitPublishedAsync(runtime, definition, topology, commit, port, save.trace)
                    : revisionCommitter.commitDraftAsync(runtime, definition, commit, port, save.trace);
                if (!metadataOnly) workspace.saveStage(EditorSaveState.COPYING);
                return result.thenAcceptAsync(outcome -> {
                    finishCommit(workspace, save, outcome);
                    MapRevisionCommitter.requireComplete(outcome);
                }, server);
            }, server).exceptionallyComposeAsync(failure -> {
                if (save.immutablePublication == null || save.outcome != null) return CompletableFuture.failedFuture(failure);
                return revisionCommitter.abortImmutableAsync(save.immutablePublication, failure).thenCompose(outcome -> {
                    finishCommit(workspace, save, outcome);
                    return CompletableFuture.failedFuture(failure);
                });
            }, server);
            var publicationIdentity = net.methanium.veiled.debug.performance.ObservedOperationIdentity.root(save.operation);
            save.result = save.result.whenCompleteAsync((ignored, failure) -> {
                if (save.compilation != null && save.compilation.isDone() && !save.compilation.isCompletedExceptionally()) {
                    var products = save.compilation.getNow(null);
                    if (products != null) products.discard();
                }
                try {
                Throwable cause = net.methanium.veiled.server.diagnostic.FailureCauses.unwrap(failure);
                var outcome = cause == null ? net.methanium.veiled.debug.performance.StartupOutcome.COMPLETED
                    : save.timedOut || cause instanceof java.util.concurrent.TimeoutException ? net.methanium.veiled.debug.performance.StartupOutcome.TIMED_OUT
                    : cause instanceof java.util.concurrent.CancellationException ? net.methanium.veiled.debug.performance.StartupOutcome.CANCELLED
                    : net.methanium.veiled.debug.performance.StartupOutcome.FAILED;
                if (kind == MapSaveTransaction.SaveKind.PUBLISHED) {
                    if (cause instanceof net.methanium.veiled.map.validation.MapCompilationException compilation
                            && capturedPathSourceStillCurrent(save)) {
                        workspace.recordCompilationIssues(request.documentRevision(), request.worldRevision(), compilation);
                    }
                    long elapsed = System.nanoTime() - publicationStarted;
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.recordWall(
                        net.methanium.veiled.debug.performance.PerformanceStage.MAP_PUBLICATION, elapsed);
                    net.methanium.veiled.debug.performance.PerformanceRegistry.shared.publicationFinished(
                        definition.id(), definition.revision(), publicationUnixMillis, elapsed, publicationIdentity, outcome);
                }
                save.trace.finish(outcome);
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
                    workspace.installPathPreview(request.documentRevision(), request.worldRevision(),
                        save.immutablePublication == null ? -1L : save.immutablePublication.intent().source().ordinal(), save.pathPreview,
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
            save.trace.finish(net.methanium.veiled.debug.performance.StartupOutcome.FAILED);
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

    private CompletableFuture<MapCompilationResult> startCompilation(MapEditorWorkspace workspace, PendingMapSave save, boolean metadataOnly,
            boolean immutable) {
        var request = save.request;
        var definition = request.definition();
        workspace.saveStage(metadataOnly ? EditorSaveState.COMMITTING : EditorSaveState.CAPTURING);
        if (!metadataOnly && request.kind() == MapSaveTransaction.SaveKind.PUBLISHED)
            progress(workspace, save, net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.CAPTURING);
        if (immutable) {
            var worldSnapshot = PublicationReceiptBinding.digest(save.runtime.runtimeId(), Long.toString(request.worldRevision()));
            save.compilation = worlds.submitArtifact(net.methanium.veiled.debug.performance.PerformanceStage.DEFERRED_CLEANUP, () -> {
                var source = repository.ensureWritableSource(definition);
                try (var pinned = repository.pinPathSource(source)) {
                    var checkpoint = new net.methanium.veiled.infrastructure.world.storage.IoCancellation();
                    LegacyPathProjection.requireDestinationMatches(pinned, definition, checkpoint::check);
                    var navigation = PinnedNavigationIdentity.capture(pinned, definition, checkpoint::check);
                    return ImmutableMapPublication.begin(repository.publications().orElseThrow(), source, definition,
                        save.operation, request.initiatedBy(), worldSnapshot,
                        PublishedWorldSnapshot.compatibility(definition.worldTemplateId(), definition.artifactRevision(), worldSnapshot), navigation);
                }
            }).thenComposeAsync(publication -> {
                save.immutablePublication = publication;
                requireSaveStillCurrent(save);
                var source = publication.intent().source();
                return compile(save, new NavigationCompileSource(source, () -> repository.pinPathSource(source), false,
                    publication.hasAuthoredPaths()));
            }, server);
        } else {
            save.compilation = metadataOnly || request.kind() == MapSaveTransaction.SaveKind.DRAFT
                ? CompletableFuture.completedFuture(null) : compile(save, null);
        }
        return save.compilation;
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

    private CompletableFuture<MapCompilationResult> compile(PendingMapSave save, NavigationCompileSource source) {
        var request = save.request;
        var key = net.methanium.veiled.infrastructure.acoustic.compilation.AcousticCompilationKey.publication(
            save.runtime.runtimeId(), request.documentRevision(), request.worldRevision());
        return worlds.compileEditorAcoustics(save.runtime, request.definition(), key, save.trace, source);
    }

    private void finishFailedProgress(MapEditorWorkspace workspace, PendingMapSave save, MapDefinition definition, Throwable failure) {
        workspace.finishProgress(save.operation, new net.methanium.veiled.map.publication.PublicationOutcome.NotCommitted(
            definition, net.methanium.veiled.map.publication.PublicationOutcome.Finalization.COMPLETE, failure));
        maps.publishProgress(workspace);
    }

    private void finishCommit(MapEditorWorkspace workspace, PendingMapSave save, net.methanium.veiled.map.publication.PublicationOutcome outcome) {
        save.outcome = outcome;
        workspace.finishProgress(save.operation, outcome);
        maps.publishProgress(workspace);
    }

    private void progress(MapEditorWorkspace workspace, PendingMapSave save,
            net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase phase) {
        if (pendingSaves.get(workspace.id()) == save && workspace.progressPhase(save.operation, phase)) maps.publishProgress(workspace);
    }

    private boolean capturedPathSourceStillCurrent(PendingMapSave save) {
        var publication = save.immutablePublication;
        return publication == null || repository.pathSourceHead(save.request.definition().id())
            .filter(publication.intent().source()::equals).isPresent();
    }

    private void requireSaveStillCurrent(PendingMapSave save) {
        var request = save.request;
        if (pendingSaves.get(request.workspaceId()) != save) throw VeiledOperationException.translated("error.veiled.map.save_cancelled");
        var workspace = maps.workspace(request.workspaceId());
        var document = workspace.document();
        if (!capturedPathSourceStillCurrent(save) || document.draftRevision() != request.documentRevision()
                || document.cartographyRevision() != save.cartographyRevision
                || document.draft().cartography() != request.definition().cartography()) {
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
            if (save.compilation == null) {
                save.cancelBeforeCompilation = true;
            } else if (!save.compilation.isDone()) {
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
