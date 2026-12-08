package net.methanium.veiled.server;

import net.methanium.veiled.server.runtime.VeiledOperationException;

import net.methanium.veiled.server.runtime.*;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.validation.GameConfigValidator;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.map.persistence.DeletionRecoveryReport.Blocker;
import net.minecraft.server.level.ServerPlayer;


public final class MapOperationsCoordinator {
    private final MapOperationsPorts.Ports ports;

    MapOperationsCoordinator(MapOperationsPorts.Ports ports) { this.ports = ports; }

    boolean hasUsableMapWorld(MapDefinition map) {
        return !net.methanium.veiled.map.persistence.MapDefinitionMigration.isLegacyWorldReference(map)
            && (net.methanium.veiled.infrastructure.world.SelectedMapSource.publication(ports.storage().maps(), map).isPresent()
                || ports.storage().worlds().templateState(map) == net.methanium.veiled.infrastructure.world.WorldState.AVAILABLE);
    }

    public boolean canOpenMapEditor(MapDefinition map) {
        return !ports.context().hosted() && map != null
            && !net.methanium.veiled.map.persistence.MapDefinitionMigration.isLegacyWorldReference(map)
            && (net.methanium.veiled.infrastructure.world.SelectedMapSource.publication(ports.storage().maps(), map).isPresent()
                || ports.storage().worlds().templateState(map, net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT).canPrepare());
    }

    boolean hasDeferredMapCleanup() {
        return ports.editing().worlds().hasDeferredCleanup();
    }

    public void setMapGameDefault(ServerPlayer admin, GameSettingKey key, String raw) {
        applyMapGameDefaults(admin, java.util.Map.of(key, raw));
    }

    public void setMapGameDefault(ServerPlayer admin, String id, String raw) {
        var draft = ports.editing().maps().draft(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        var definition = net.methanium.veiled.config.settings.GameSettingCatalog.require(id);
        GameConfig updated = definition.set(draft.gameDefaults(), raw);
        applyValidatedMapDefaults(admin, draft, updated);
    }

    void applyMapGameDefaults(ServerPlayer admin, java.util.Map<GameSettingKey, String> changes) {
        var draft = ports.editing().maps().draft(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        GameConfig updated = net.methanium.veiled.config.model.GameConfigEditor.apply(draft.gameDefaults(), changes);
        applyValidatedMapDefaults(admin, draft, updated);
    }

    private void applyValidatedMapDefaults(ServerPlayer admin, net.methanium.veiled.map.authoring.MapDraft draft, GameConfig updated) {
        if (draft.id().equals(ports.context().configuration().waitingConfig().mapId())) {
            GameConfigValidator.validate(GameConfigResolver.resolve(updated, ports.context().configuration().waitingConfig().gameOverrides()));
        }
        ports.editing().maps().setGameDefaults(admin, updated);
    }

    public void openMapEditor(ServerPlayer editor, String mapId) {
        ports.context().requireEditable();
        requireNoMapPreview(editor);
        ports.editing().worlds().open(editor, mapId);
    }

    public java.util.concurrent.CompletableFuture<Void> migrateEditorBoundaryV2(ServerPlayer admin) {
        ports.context().requireEditable();
        var editor = ports.editing().maps();
        var candidate = editor.prepareBoundaryMigration(admin);
        var status = editor.status(admin.getUUID());
        var repository = ports.storage().maps();
        var source = repository.pathSourceHead(candidate.id());
        if (source.isEmpty()) throw new IllegalArgumentException("Boundary migration requires an immutable source revision");
        var publication = repository.sourcePublication(candidate.id());
        var reservation = ports.storage().operations().reserve(candidate.id(), candidate.worldTemplateId());
        try {
            return ports.storage().operations().submit(reservation, () -> {
                try (var pinned = repository.pinPathSource(source.orElseThrow());
                        var published = publication.isPresent() ? repository.publications().orElseThrow()
                            .leasePublication(publication.orElseThrow().operationId()) : null) {
                    var report = new net.methanium.veiled.map.publication.MapValidationService().validateDefinition(candidate);
                    if (!report.valid()) throw VeiledOperationException.validation("error.veiled.map.publish_blocked", report.issues());
                    return candidate;
                }
            }).thenAcceptAsync(validated -> {
                if (!repository.pathSourceHead(candidate.id()).equals(source) || !repository.sourcePublication(candidate.id()).equals(publication))
                    throw VeiledOperationException.translated("error.veiled.map.definition_changed_save_again");
                editor.applyBoundaryMigration(admin, status.sessionId(), status.draftRevision());
            }, ports.context().server()).whenCompleteAsync((ignored, failure) -> reservation.close(), ports.context().server()).copy();
        } catch (RuntimeException | Error failure) {
            reservation.close();
            throw failure;
        }
    }

    public void migrateLegacyMap(ServerPlayer administrator, String mapId) {
        requireMapMigrationAvailable();
        ports.editing().worlds().migrateLegacy(administrator, mapId);
    }

    void requireMapMigrationAvailable() {
        ports.context().requireEditable();
        ports.context().requireWaiting();
        if (ports.editing().maps().hasActiveSessions() || ports.editing().worlds().hasPendingPreparation()
                || ports.editing().worlds().hasRegisteredRuntimes() || ports.editing().previews().hasAnyRuntimeOrCleanup()) {
            throw VeiledOperationException.translated("error.veiled.map.close_editors_before_migration");
        }
    }

    void requireNoMapPreview(ServerPlayer editor) {
        if (ports.editing().previews().hasMapPreview(editor.getUUID())) throw VeiledOperationException.translated("error.veiled.map.exit_preview_first");
    }

    public CompletableFuture<Void> createMapEditor(ServerPlayer editor, String mapId, double radius) {
        return createEditor(editor, mapId, radius, null, MapKind.MATCH);
    }

    public CompletableFuture<Void> importMapEditor(ServerPlayer editor, String mapId, String directory, double radius) {
        java.nio.file.Path path = java.nio.file.Path.of(directory);
        if (path.isAbsolute() || path.normalize().startsWith("..")) {
            throw new IllegalArgumentException("Use a world directory inside the server folder");
        }
        return createEditor(editor, mapId, radius, new WorldSource.Directory(path, "minecraft:overworld"), MapKind.MATCH);
    }

    public CompletableFuture<Void> cloneMapEditor(ServerPlayer editor, String mapId, String dimension, double radius) {
        return createEditor(editor, mapId, radius, new WorldSource.ExistingLevel(dimension), MapKind.MATCH);
    }

    public CompletableFuture<Void> forkMap(ServerPlayer editor, String sourceId, String targetId) {
        return forkEditor(editor, sourceId, targetId, false);
    }

    public CompletableFuture<Void> createLobbyEditor(ServerPlayer editor, String mapId, double radius) {
        var source = new WorldSource.Generated(net.minecraft.world.level.dimension.LevelStem.OVERWORLD.identifier().toString());
        return createEditor(editor, mapId, radius, source, MapKind.LOBBY);
    }

    public CompletableFuture<Void> forkLobbyEditor(ServerPlayer editor, String sourceId, String targetId) {
        return forkEditor(editor, sourceId, targetId, true);
    }

    private CompletableFuture<Void> createEditor(ServerPlayer editor, String id, double radius, WorldSource source, MapKind kind) {
        return ports.editing().worlds().create(editor, id, radius, source, kind, () -> requireCreationAuthority(editor));
    }

    private CompletableFuture<Void> forkEditor(ServerPlayer editor, String sourceId, String targetId, boolean lobby) {
        requireCreationAuthority(editor);
        return ports.editing().worlds().cloneMap(editor, sourceId, targetId, lobby, () -> requireCreationAuthority(editor));
    }

    private void requireCreationAuthority(ServerPlayer editor) {
        ports.context().requireEditable();
        ports.context().requireWaiting();
        requireNoMapPreview(editor);
    }

    public java.util.concurrent.CompletableFuture<Void> recoverMapEditorSave(ServerPlayer editor) {
        return ports.editing().worlds().recoverCheckpoint(editor);
    }

    public java.util.concurrent.CompletableFuture<Void> saveMapEditor(ServerPlayer editor) {
        return savePrepared(editor, ports.editing().worlds()::checkpoint);
    }

    public java.util.concurrent.CompletableFuture<Void> saveMapDraft(ServerPlayer editor) {
        return ports.editing().worlds().checkpointDraft(editor, ports.editing().maps().prepareDraftSave(editor));
    }

    public java.util.concurrent.CompletableFuture<Void> saveDraftAndExitMapEditor(ServerPlayer editor) {
        return ports.editing().worlds().checkpointDraftAndExit(editor, ports.editing().maps().prepareDraftSave(editor));
    }

    public java.util.concurrent.CompletableFuture<Void> exitMapEditor(ServerPlayer editor) {
        var workspace = ports.editing().maps().workspaceFor(editor.getUUID());
        workspace.requireEditable();
        if (ports.editing().maps().status(editor.getUUID()).dirty())
            throw VeiledOperationException.translated("error.veiled.map.editor_unsaved_changes");
        return ports.editing().worlds().exitPreserving(editor);
    }

    public java.util.concurrent.CompletableFuture<Void> saveAndExitMapEditor(ServerPlayer editor) {
        return savePrepared(editor, ports.editing().worlds()::saveAndExitPrepared);
    }

    private java.util.concurrent.CompletableFuture<Void> savePrepared(ServerPlayer editor,
            java.util.function.BiFunction<ServerPlayer, MapDefinition, java.util.concurrent.CompletableFuture<Void>> operation) {
        MapDefinition definition = ports.editing().maps().prepareDraftSave(editor);
        boolean selected = definition.kind() == net.methanium.veiled.map.model.MapKind.MATCH
            && definition.id().equals(ports.context().configuration().waitingConfig().mapId());
        if (selected) ports.context().configuration().resolveGameConfig(definition, ports.context().configuration().waitingConfig().gameOverrides());
        return operation.apply(editor, definition).whenComplete((ignored, failure) -> {
            if (selected && wasCommitted(definition)) ports.context().configuration().gameSettingsChanged();
        });
    }

    boolean wasCommitted(MapDefinition definition) {
        MapDefinition current = ports.storage().maps().get(definition.id());
        return current != null && current.revision() == definition.revision();
    }

    public void cancelMapEditor(ServerPlayer editor) { ports.editing().worlds().cancel(editor); }

    public int cleanupMapRuntimes() {
        ports.context().requireWaiting();
        return ports.editing().worlds().retryDeferredCleanup();
    }

    public java.util.concurrent.CompletableFuture<Void> reloadMaps() {
        ports.context().requireWaiting();
        if (!canReloadMaps()) {
            throw VeiledOperationException.translated("error.veiled.map.reload_blocked_while_editing");
        }
        return ports.storage().recovery().retryMapRecovery().thenRunAsync(() -> {
        String selectedId = ports.context().configuration().waitingConfig().mapId();
        if (selectedId != null) {
            MapDefinition selected = ports.storage().maps().get(selectedId);
            if (selected == null) {
                net.methanium.veiled.Veiled.LOGGER.warn("Map '{}' remains selected but unavailable", selectedId);
            } else {
                try {
                    ports.context().configuration().resolveGameConfig(selected, ports.context().configuration().waitingConfig().gameOverrides());
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.warn("Selected map '{}' has invalid settings", selectedId, failure);
                }
            }
        }
        ports.context().configuration().gameSettingsChanged();
        }, ports.context().server()).copy();
    }

    public boolean canReloadMaps() {
        return !ports.storage().operations().busy() && ports.context().waiting() && !ports.editing().maps().hasActiveSessions()
            && !ports.editing().worlds().hasPendingPreparation() && !ports.editing().worlds().hasRegisteredRuntimes()
            && !ports.editing().previews().hasAnyRuntimeOrCleanup() && !ports.context().cleanupPending();
    }

    public boolean canDeleteMapNow() {
        var maps = ports.storage().maps();
        return deletionIdle() && (!maps.sourceCatalogueEntries().isEmpty()
            || maps.editableMaps().stream().anyMatch(map -> canDeleteMap(map.id())));
    }

    public boolean canDeleteMap(String id) {
        var maps = ports.storage().maps();
        if (maps.pathSourceHead(id).isPresent()) return true;

        var map = maps.getEditable(id);
        return map != null && !id.equals(ports.context().configuration().waitingConfig().mapId())
            && !maps.deletionJournalUnavailable() && !maps.hasUnresolvedDeletion(id, map.worldTemplateId())
            && maps.templateDeletionBlocker(map.worldTemplateId(), id) == null;
    }

    private boolean deletionIdle() {
        return !ports.storage().operations().busy() && ports.context().waiting() && !ports.editing().maps().hasActiveSessions() && !ports.editing().worlds().hasPendingPreparation()
            && !ports.editing().worlds().hasRegisteredRuntimes() && !ports.editing().worlds().hasDeferredCleanup()
            && !ports.editing().previews().hasAnyRuntimeOrCleanup()
            && !ports.context().cleanupPending();
    }

    public java.util.concurrent.CompletableFuture<Void> deleteMap(String id) {
        ports.context().requireEditable();
        ports.context().requireWaiting();
        if (!deletionIdle()) {
            throw VeiledOperationException.translated("error.veiled.map.close_editors_before_delete");
        }
        if (ports.storage().maps().pathSourceHead(id).isPresent()) return retireMap(id);

        MapDefinition map = ports.storage().maps().requireEditable(id);
        if (ports.storage().worlds().artifactPins().references(map.worldTemplateId())) throw new IllegalStateException("Map artifacts are retained by a lobby release");
        if (id.equals(ports.context().configuration().waitingConfig().mapId())) throw VeiledOperationException.translated("error.veiled.map.select_other_before_delete");
        var templateBlocker = ports.storage().maps().templateDeletionBlocker(map.worldTemplateId(), id);
        if (templateBlocker == Blocker.TEMPLATE_REFERENCE) {
            throw VeiledOperationException.translated("error.veiled.map.template_shared");
        }
        if (templateBlocker != null) {
            throw new IllegalStateException("Verify published map definitions before deleting template artifacts");
        }
        if (!ports.storage().maps().loadProblems().isEmpty()) {
            throw new IllegalStateException("Resolve map-loading problems before deleting artifacts");
        }
        String templateId = map.worldTemplateId();
        var maps = ports.storage().maps();
        var reservation = ports.storage().operations().reserve();
        try {
            maps.requireDeletionIdentitiesAvailable(id, templateId);
            if (maps.deletionJournalUnavailable()) throw new IllegalStateException("Map deletion journal requires recovery");

            String quarantineId = java.util.UUID.randomUUID().toString();
            maps.retainDeletion(id, templateId, quarantineId);
            var moved = ports.storage().operations().submit(reservation, () -> {
                if (ports.storage().worlds().artifactPins().references(templateId))
                    throw new IllegalStateException("Map artifacts are retained by a lobby release");
                if (ports.storage().saves().hasTransactionForTemplate(templateId))
                    throw new IllegalStateException("Resolve map-save transactions before deleting artifacts");

                var revisions = new java.util.TreeSet<Long>(ports.storage().templates().revisions(templateId));
                revisions.addAll(ports.storage().templates().matchVariants().revisions(templateId));
                revisions.addAll(ports.storage().acoustics().revisions(templateId));
                revisions.addAll(ports.storage().acoustics().navigationArtifacts().revisions(templateId));
                var deletion = new net.methanium.veiled.map.persistence.MapDeletionTransaction(id, templateId,
                    revisions.stream().toList(), net.methanium.veiled.map.persistence.MapDeletionTransaction.Stage.PREPARED,
                    quarantineId);
                ports.storage().deletions().save(deletion);
                maps.persistDelete(id, quarantineId);
                return null;
            });
            return moved.handleAsync((ignored, failure) ->
                ports.storage().recovery().recoverDeletionReserved(reservation, id).<Void>handle((report, recoveryFailure) -> {
                    var entry = report == null ? null : report.entries().get(id);
                    if (entry != null && entry.disposition() ==
                            net.methanium.veiled.map.persistence.DeletionRecoveryReport.Disposition.COMPLETED) return null;
                    if (failure != null) {
                        if (recoveryFailure != null && recoveryFailure != failure) failure.addSuppressed(recoveryFailure);
                        throw new java.util.concurrent.CompletionException(failure);
                    }
                    if (recoveryFailure != null) throw new java.util.concurrent.CompletionException(recoveryFailure);
                    throw new IllegalStateException("Map deletion " + id + " remains unresolved: "
                        + (entry == null ? "journal unavailable" : entry.blocker()));
                }), ports.context().server()).thenCompose(result -> result).whenCompleteAsync((ignored, failure) -> {
                try { ports.storage().worlds().invalidateTemplateAvailability(); }
                finally { reservation.close(); }
            }, ports.context().server()).copy();
        } catch (RuntimeException | Error failure) {
            net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(reservation, failure);
            throw failure;
        }
    }

    private java.util.concurrent.CompletableFuture<Void> retireMap(String id) {
        var maps = ports.storage().maps();
        var expected = maps.prepareRetirement(id);
        var operations = ports.storage().operations();
        var reservation = operations.reserve();
        return operations.submit(reservation, () -> {
            maps.persistRetirement(expected);
            return expected;
        }).thenAcceptAsync(receipt -> {
            maps.installRetirement(receipt);
            ports.context().configuration().gameSettingsChanged();
        }, ports.context().server()).whenCompleteAsync((ignored, failure) -> reservation.close(), ports.context().server()).copy();
    }

    boolean canMigrateMapWorldNow() {
        return ports.context().waiting()
            && ports.storage().maps().hasLegacyMaps()
            && !ports.editing().maps().hasActiveSessions()
            && !ports.editing().worlds().hasPendingPreparation()
            && !ports.editing().worlds().hasRegisteredRuntimes()
            && !ports.editing().previews().hasAnyRuntimeOrCleanup();
    }
}

final class MapOperationsPorts {
    interface Storage {
        net.methanium.veiled.map.persistence.MapRepository maps();
        net.methanium.veiled.map.persistence.MapStorageCoordinator operations();
        net.methanium.veiled.map.persistence.MapDeletionTransactionStore deletions();
        net.methanium.veiled.map.persistence.MapSaveTransactionStore saves();
        net.methanium.veiled.infrastructure.world.template.WorldTemplateStore templates();
        net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acoustics();
        net.methanium.veiled.server.runtime.MapRecoveryCoordinator recovery();
        net.methanium.veiled.infrastructure.world.api.MapWorlds worlds();
    }
    interface Editing {
        net.methanium.veiled.map.authoring.MapAdministrationService maps();
        net.methanium.veiled.map.runtime.MapEditorWorldController worlds();
        MapPreviewCoordinator previews();
    }
    interface Context {
        net.minecraft.server.MinecraftServer server();
        WaitingConfigurationCoordinator configuration();
        boolean hosted();
        boolean waiting();
        boolean cleanupPending();
        void requireWaiting();
        void requireEditable();
    }
    record Ports(Storage storage, Editing editing, Context context) {}
    record StorageOwners(net.methanium.veiled.map.persistence.MapRepository maps,
            net.methanium.veiled.map.persistence.MapStorageCoordinator operations,
            net.methanium.veiled.map.persistence.MapDeletionTransactionStore deletions,
            net.methanium.veiled.map.persistence.MapSaveTransactionStore saves,
            net.methanium.veiled.infrastructure.world.template.WorldTemplateStore templates,
            net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acoustics,
            net.methanium.veiled.server.runtime.MapRecoveryCoordinator recovery,
            net.methanium.veiled.infrastructure.world.api.MapWorlds worlds) implements Storage {}
    record EditingOwners(net.methanium.veiled.map.authoring.MapAdministrationService maps,
            net.methanium.veiled.map.runtime.MapEditorWorldController worlds,
            MapPreviewCoordinator previews) implements Editing {}
    record RoomContext(net.minecraft.server.MinecraftServer server, WaitingConfigurationCoordinator configuration,
            boolean hosted, java.util.function.BooleanSupplier waitingState, java.util.function.BooleanSupplier cleanupState,
            Runnable waitingGuard, Runnable editableGuard) implements Context {
        public boolean waiting() { return waitingState.getAsBoolean(); }
        public boolean cleanupPending() { return cleanupState.getAsBoolean(); }
        public void requireWaiting() { waitingGuard.run(); }
        public void requireEditable() { editableGuard.run(); }
    }
    private MapOperationsPorts() {}
}
