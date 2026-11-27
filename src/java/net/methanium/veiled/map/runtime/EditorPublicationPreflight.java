package net.methanium.veiled.map.runtime;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.world.api.EditorInspectionWorlds;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.map.authoring.MapEditorWorkspace;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.ImmutableMapPublication;
import net.methanium.veiled.map.persistence.LegacyPathProjection;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveTransaction;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

final class EditorPublicationPreflight {
    private record Pending(RuntimeMap runtime, CompletableFuture<Void> result) {}
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final MinecraftServer server;
    private final MapAdministrationService maps;
    private final MapRepository repository;
    private final EditorInspectionWorlds worlds;
    private final EditorRuntimeRegistry runtimes;
    private boolean closing;

    EditorPublicationPreflight(MinecraftServer server, MapAdministrationService maps, MapRepository repository,
            EditorInspectionWorlds worlds, EditorRuntimeRegistry runtimes) {
        this.server = server;
        this.maps = maps;
        this.repository = repository;
        this.worlds = worlds;
        this.runtimes = runtimes;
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
            && !workspace.hasWorldChanges(runtimes.worldRevision(workspace.runtime()));
        if (!candidate) return continuation.apply(null);
        var definition = proposed.withArtifactRevision(previous.artifactRevision());
        long documentRevision = workspace.document().draftRevision();
        long baseRevision = workspace.document().baseMapRevision();
        var result = new CompletableFuture<Void>();
        pending.put(workspace.id(), new Pending(workspace.runtime(), result));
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
                return continuation.apply(workspace.hasWorldChanges(runtimes.worldRevision(workspace.runtime())) ? null : plan);
            }, server);
            admission.thenCompose(Function.identity()).whenCompleteAsync((ignored, failure) -> {
                try {
                    if (admission.isCompletedExceptionally()) abort.accept(failure);
                } finally {
                    pending.remove(workspace.id());
                    if (failure == null) result.complete(null);
                    else result.completeExceptionally(failure);
                }
            }, server);
        } catch (RuntimeException | Error failure) {
            pending.remove(workspace.id());
            throw failure;
        }
        return result.copy();
    }

    void requireAttachment(ServerPlayer editor, MapEditorWorkspace workspace, long documentRevision, long baseRevision) {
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

    boolean saving(RuntimeMap runtime) { return pending.values().stream().anyMatch(operation -> operation.runtime() == runtime); }
    List<CompletableFuture<Void>> shutdown() {
        closing = true;
        return pending.values().stream().map(Pending::result).toList();
    }
}
