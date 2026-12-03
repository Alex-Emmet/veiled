package net.methanium.veiled.map.runtime;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.ImmutableMapPublication;
import net.methanium.veiled.map.persistence.LegacyPathProjection;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.publication.PublicationOutcome;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

final class EditorPublicationPreflight {
    private static final class Pending {
        final RuntimeMap runtime;

        Pending(RuntimeMap runtime) {
            this.runtime = runtime;
        }
    }

    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<UUID, RuntimeMap> destinationChecks = new HashMap<>();
    private final MinecraftServer server;
    private final Executor serverTasks;
    private final MapAdministrationService maps;
    private final MapRepository repository;
    private final EditorInspectionWorlds worlds;
    private final EditorRuntimeRegistry runtimes;
    private boolean closing;

    EditorPublicationPreflight(MinecraftServer server, MapAdministrationService maps, MapRepository repository,
            EditorInspectionWorlds worlds, EditorRuntimeRegistry runtimes, Executor serverTasks) {
        this.server = server;
        this.serverTasks = serverTasks;
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
        this.runtimes = runtimes;
    }

    CompletableFuture<Void> publishAfterDestinationCheck(ServerPlayer editor, MapEditorWorkspace workspace, MapDefinition definition,
            UUID operation, Supplier<CompletableFuture<Void>> checkpoint, Function<Boolean, CompletableFuture<Void>> publish) {
        if (closing) throw new IllegalStateException("Editor publication is shutting down");
        if (destinationChecks.containsKey(workspace.id()))
            throw VeiledOperationException.translated("error.veiled.map.workspace_saving");

        var previous = repository.getEditable(definition.id());
        long documentRevision = workspace.document().draftRevision();
        long baseRevision = workspace.document().baseMapRevision();
        try {
            beginProgress(workspace, operation, MapSaveTransaction.SaveKind.PUBLISHED, false);
            var check = worlds.submitArtifact(PerformanceStage.MAP_EDITOR_VALIDATE,
                () -> previous == null || !LegacySourceReader.destinations(previous).equals(LegacySourceReader.destinations(definition)))
                .thenComposeAsync(needsCheckpoint -> {
                    if (closing) throw new java.util.concurrent.CancellationException("Editor publication is shutting down");
                    requireAttachment(editor, workspace, documentRevision, baseRevision);
                    if (!needsCheckpoint) return publish.apply(false);
                    return checkpoint.get().thenComposeAsync(ignored -> {
                        requireAttachment(editor, workspace, documentRevision, definition.revision());
                        return publish.apply(true);
                    }, serverTasks);
                }, serverTasks).whenCompleteAsync((ignored, failure) -> {
                    destinationChecks.remove(workspace.id());
                    if (failure != null) failProgress(workspace, operation, definition, failure);
                }, serverTasks);
            if (!check.isDone()) destinationChecks.put(workspace.id(), workspace.runtime());
            return check.copy();
        } catch (RuntimeException | Error failure) {
            failProgress(workspace, operation, definition, failure);
            throw failure;
        }
    }

    void beginProgress(MapEditorWorkspace workspace, UUID operation, MapSaveTransaction.SaveKind kind, boolean automatic) {
        var current = workspace.progress();
        if (current != null && current.operationId().equals(operation)
                && current.outcome() == EditorSaveProgress.Outcome.RUNNING) return;
        workspace.beginProgress(operation,
            kind == MapSaveTransaction.SaveKind.DRAFT ? EditorSaveProgress.Purpose.DRAFT : EditorSaveProgress.Purpose.PUBLISH,
            automatic ? EditorSaveProgress.Origin.AUTOMATIC_CHECKPOINT : EditorSaveProgress.Origin.USER);
        maps.publishProgress(workspace);
    }

    void failProgress(MapEditorWorkspace workspace, UUID operation, MapDefinition definition, Throwable failure) {
        var current = workspace.progress();
        if (current == null || !current.operationId().equals(operation)
                || current.outcome() != EditorSaveProgress.Outcome.RUNNING) return;
        workspace.finishProgress(operation, new PublicationOutcome.NotCommitted(
            definition, PublicationOutcome.Finalization.COMPLETE, failure));
        maps.publishProgress(workspace);
    }

    CompletableFuture<Void> validate(MapEditorWorkspace workspace, EditorPublicationOperation save, Runnable requireCurrent) {
        var definition = save.request.definition();
        var book = definition.cartography();
        var cartography = book == null ? CompletableFuture.completedFuture(new ValidationReport(List.of()))
            : worlds.submitArtifact(PerformanceStage.MAP_EDITOR_VALIDATE, () -> new CartographyValidator().validate(book));
        return cartography.thenComposeAsync(report -> {
            if (closing) throw new java.util.concurrent.CancellationException("Editor publication is shutting down");
            save.cancellation.check();
            requireCurrent.run();
            save.terrainValidation = maps.awaitPublicationTerrain(workspace, definition);
            return save.terrainValidation.<Void>handleAsync((terrain, failure) -> {
                save.terrainValidation = null;
                if (closing) throw new java.util.concurrent.CancellationException("Editor publication is shutting down");
                requireCurrent.run();
                if (failure != null) throw new java.util.concurrent.CompletionException(failure);
                maps.requireValidPublication(workspace, definition, report, terrain);
                return null;
            }, serverTasks);
        }, serverTasks);
    }

    CompletableFuture<Void> begin(ServerPlayer editor, MapDefinition proposed, MapSaveTransaction.SaveKind kind,
            MapEditorWorkspace workspace, Consumer<Throwable> abort,
            Function<ImmutableMapPublication.ReusePlan, CompletableFuture<Void>> continuation) {
        if (closing) throw new IllegalStateException("Editor publication is shutting down");
        var previous = repository.get(proposed.id());
        var retained = repository.getEditable(proposed.id());
        boolean candidate = kind == MapSaveTransaction.SaveKind.PUBLISHED && repository.usesWritableSource(proposed.id())
            && workspace.document().persisted() && previous != null && retained != null
            && retained.revision() == workspace.document().baseMapRevision()
            && retained.artifactRevision() == previous.artifactRevision() && proposed.sameGeometryAs(previous)
            && runtimes.contentEvidence(workspace.runtime()) == EditorContentEvidence.TRACKED
            && !workspace.hasWorldChanges(runtimes.worldRevision(workspace.runtime()));
        if (!candidate) return continuation.apply(null);
        var definition = proposed.withArtifactRevision(previous.artifactRevision());
        long documentRevision = workspace.document().draftRevision();
        long baseRevision = workspace.document().baseMapRevision();
        var result = new CompletableFuture<Void>();
        var owner = new Pending(workspace.runtime());
        pending.put(workspace.id(), owner);
        try {
            var admission = worlds.submitArtifact(PerformanceStage.MAP_EDITOR_VALIDATE, () -> {
                var source = repository.ensureWritableSource(definition);
                try (var pinned = repository.pinPathSource(source)) {
                    var navigation = captureNavigation(pinned, definition);
                    return ImmutableMapPublication.planReuse(repository.publications().orElseThrow(), source, definition, navigation).orElse(null);
                }
            }).thenApplyAsync(plan -> {
                if (closing) throw new java.util.concurrent.CancellationException("Editor publication is shutting down");
                requireAttachment(editor, workspace, documentRevision, baseRevision);
                boolean reusable = runtimes.contentEvidence(workspace.runtime()) == EditorContentEvidence.TRACKED
                    && !workspace.hasWorldChanges(runtimes.worldRevision(workspace.runtime()));
                return continuation.apply(reusable ? plan : null);
            }, serverTasks);
            admission.thenCompose(Function.identity()).whenCompleteAsync((ignored, failure) -> {
                try {
                    if (admission.isCompletedExceptionally()) abort.accept(failure);
                } finally {
                    pending.remove(workspace.id(), owner);
                    if (failure == null) result.complete(null);
                    else result.completeExceptionally(failure);
                }
            }, serverTasks);
        } catch (RuntimeException | Error failure) {
            pending.remove(workspace.id(), owner);
            throw failure;
        }
        return result.copy();
    }

    private void requireAttachment(ServerPlayer editor, MapEditorWorkspace workspace, long documentRevision, long baseRevision) {
        if (server.getPlayerList().getPlayer(editor.getUUID()) != editor || maps.workspaceFor(editor.getUUID()) != workspace
                || workspace.document().draftRevision() != documentRevision || workspace.document().baseMapRevision() != baseRevision) {
            throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
        }
    }

    CompletableFuture<ImmutableMapPublication> admitPublication(MapDefinition definition, UUID operation, UUID actor,
            net.methanium.veiled.map.publication.PublicationRepository.Digest worldSnapshot, ImmutableMapPublication.ReusePlan reuse) {
        return worlds.submitArtifact(PerformanceStage.DEFERRED_CLEANUP, () -> {
            if (reuse != null) return ImmutableMapPublication.beginReuse(repository.publications().orElseThrow(), reuse, operation, actor);
            var source = repository.ensureWritableSource(definition);
            try (var pinned = repository.pinPathSource(source)) {
                var navigation = captureNavigation(pinned, definition);
                return ImmutableMapPublication.begin(repository.publications().orElseThrow(), source, definition,
                    operation, actor, worldSnapshot, net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot
                        .compatibility(definition.worldTemplateId(), definition.artifactRevision(), worldSnapshot), navigation);
            }
        });
    }

    private static PinnedNavigationIdentity captureNavigation(PathSourceRepository.View pinned, MapDefinition definition)
            throws IOException {
        var cancellation = new IoCancellation();
        LegacyPathProjection.requireDestinationMatches(pinned, definition, cancellation::check);
        return PinnedNavigationIdentity.capture(pinned, definition, cancellation::check);
    }

    boolean saving(RuntimeMap runtime) {
        return pending.values().stream().anyMatch(operation -> operation.runtime == runtime)
            || destinationChecks.values().stream().anyMatch(world -> world == runtime);
    }

    void beginShutdown() { closing = true; }
    boolean settled() { return pending.isEmpty() && destinationChecks.isEmpty(); }
}
