package net.methanium.veiled.server;

import net.methanium.veiled.server.runtime.*;

import java.util.Map;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.validation.GameConfigValidator;
import net.methanium.veiled.config.settings.GameSettingKey;
import net.methanium.veiled.map.model.MapDefinition;
import net.minecraft.server.level.ServerPlayer;


public final class MapOperationsCoordinator {
    private final GameManager manager;

    MapOperationsCoordinator(GameManager manager) { this.manager = manager; }

    boolean hasUsableMapWorld(MapDefinition map) {
        return !net.methanium.veiled.map.persistence.MapDefinitionMigration.isLegacyWorldReference(map)
            && manager.worldHost.templateState(map) == net.methanium.veiled.infrastructure.world.WorldState.AVAILABLE;
    }

    public boolean canOpenMapEditor(MapDefinition map) {
        return !manager.installedSources() && map != null
            && !net.methanium.veiled.map.persistence.MapDefinitionMigration.isLegacyWorldReference(map)
            && manager.worldHost.templateState(map, net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT)
                == net.methanium.veiled.infrastructure.world.WorldState.AVAILABLE;
    }

    boolean hasDeferredMapCleanup() {
        return manager.editorWorlds.hasDeferredCleanup();
    }

    public void setMapGameDefault(ServerPlayer admin, GameSettingKey key, String raw) {
        applyMapGameDefaults(admin, java.util.Map.of(key, raw));
    }

    public void setMapGameDefault(ServerPlayer admin, String id, String raw) {
        var draft = manager.mapAdmin.draft(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        var definition = net.methanium.veiled.config.settings.GameSettingCatalog.require(id);
        GameConfig updated = definition.set(draft.gameDefaults(), raw);
        applyValidatedMapDefaults(admin, draft, updated);
    }

    void applyMapGameDefaults(ServerPlayer admin, java.util.Map<GameSettingKey, String> changes) {
        var draft = manager.mapAdmin.draft(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        GameConfig updated = net.methanium.veiled.config.model.GameConfigEditor.apply(draft.gameDefaults(), changes);
        applyValidatedMapDefaults(admin, draft, updated);
    }

    private void applyValidatedMapDefaults(ServerPlayer admin, net.methanium.veiled.map.authoring.MapDraft draft, GameConfig updated) {
        if (draft.id().equals(manager.configuration.waitingConfig().mapId())) {
            GameConfigValidator.validate(GameConfigResolver.resolve(updated, manager.configuration.waitingConfig().gameOverrides()));
        }
        manager.mapAdmin.setGameDefaults(admin, updated);
    }

    public void openMapEditor(ServerPlayer editor, String mapId) {
        manager.requireEditableSources();
        requireNoMapPreview(editor);
        manager.editorWorlds.open(editor, mapId);
    }

    public void migrateLegacyMap(ServerPlayer administrator, String mapId) {
        requireMapMigrationAvailable();
        manager.editorWorlds.migrateLegacy(administrator, mapId);
    }

    void requireMapMigrationAvailable() {
        manager.requireEditableSources();
        manager.requireWaiting();
        if (manager.mapAdmin.hasActiveSessions() || manager.editorWorlds.hasPendingPreparation()
                || manager.editorWorlds.hasRegisteredRuntimes() || !manager.previews.mapPreviews.isEmpty() || !manager.previews.pendingPreviews.isEmpty()
                || !manager.previews.deferredPreviewCleanup.isEmpty()) {
            throw VeiledOperationException.translated("error.veiled.map.close_editors_before_migration");
        }
    }

    void requireNoMapPreview(ServerPlayer editor) {
        if (manager.previews.hasMapPreview(editor.getUUID())) throw VeiledOperationException.translated("error.veiled.map.exit_preview_first");
    }

    public void createMapEditor(ServerPlayer editor, String mapId, double radius) {
        requireNoMapPreview(editor);
        requireUnusedMapId(mapId);
        manager.editorWorlds.create(editor, mapId, radius);
    }

    public void importMapEditor(ServerPlayer editor, String mapId, String directory, double radius) {
        requireNoMapPreview(editor);
        java.nio.file.Path path = java.nio.file.Path.of(directory);
        if (path.isAbsolute() || path.normalize().startsWith("..")) {
            throw new IllegalArgumentException("Use a world directory inside the server folder");
        }
        requireUnusedMapId(mapId);
        manager.editorWorlds.create(editor, mapId, radius,
            new net.methanium.veiled.infrastructure.world.WorldSource.Directory(path, "minecraft:overworld"));
    }

    public void cloneMapEditor(ServerPlayer editor, String mapId, String dimension, double radius) {
        requireNoMapPreview(editor);
        requireUnusedMapId(mapId);
        manager.editorWorlds.create(editor, mapId, radius, new net.methanium.veiled.infrastructure.world.WorldSource.ExistingLevel(dimension));
    }

    public void forkMap(ServerPlayer editor, String sourceId, String targetId) {
        requireNoMapPreview(editor);
        requireUnusedMapId(targetId);
        manager.editorWorlds.cloneMap(editor, sourceId, targetId);
    }

    void requireUnusedMapId(String id) {
        manager.requireEditableSources();
        boolean deletionPending = manager.deletionTransactions.loadAll().stream()
            .anyMatch(transaction -> transaction.mapId().equals(id) || transaction.templateId().equals(id));
        boolean savePending = manager.mapSaveTransactions.hasTransactionForTemplate(id);
        if (manager.templateStore.hasRevisionDirectory(id)
                || manager.templateStore.matchVariants().hasRevisionDirectory(id)
                || manager.acousticArtifacts.hasRevisions(id)
                || manager.acousticArtifacts.navigationArtifacts().hasRevisions(id)
                || manager.mapSaveTransactions.hasAbandonedTemplate(id)
                || deletionPending || savePending) {
            throw VeiledOperationException.translated("error.veiled.map.duplicate_id", id);
        }
    }

    public java.util.concurrent.CompletableFuture<Void> recoverMapEditorSave(ServerPlayer editor) {
        return manager.editorWorlds.recoverCheckpoint(editor);
    }

    public java.util.concurrent.CompletableFuture<Void> saveMapEditor(ServerPlayer editor) {
        return savePrepared(editor, manager.editorWorlds::checkpoint);
    }

    public java.util.concurrent.CompletableFuture<Void> saveMapDraft(ServerPlayer editor) {
        return manager.editorWorlds.checkpointDraft(editor, manager.mapAdmin.prepareDraftSave(editor));
    }

    public java.util.concurrent.CompletableFuture<Void> saveDraftAndExitMapEditor(ServerPlayer editor) {
        return manager.editorWorlds.checkpointDraftAndExit(editor, manager.mapAdmin.prepareDraftSave(editor));
    }

    public void exitMapEditor(ServerPlayer editor) {
        var workspace = manager.mapAdmin.workspaceFor(editor.getUUID());
        workspace.requireEditable();
        if (manager.mapAdmin.status(editor.getUUID()).dirty())
            throw VeiledOperationException.translated("error.veiled.map.editor_unsaved_changes");
        manager.editorWorlds.cancel(editor);
    }

    public java.util.concurrent.CompletableFuture<Void> saveAndExitMapEditor(ServerPlayer editor) {
        return savePrepared(editor, manager.editorWorlds::saveAndExitPrepared);
    }

    private java.util.concurrent.CompletableFuture<Void> savePrepared(ServerPlayer editor,
            java.util.function.BiFunction<ServerPlayer, MapDefinition, java.util.concurrent.CompletableFuture<Void>> operation) {
        MapDefinition definition = manager.mapAdmin.prepareSave(editor);
        boolean selected = definition.kind() == net.methanium.veiled.map.model.MapKind.MATCH
            && definition.id().equals(manager.configuration.waitingConfig().mapId());
        if (selected) manager.configuration.resolveGameConfig(definition, manager.configuration.waitingConfig().gameOverrides());
        return operation.apply(editor, definition).whenComplete((ignored, failure) -> {
            if (selected && wasCommitted(definition)) manager.configuration.gameSettingsChanged();
        });
    }

    boolean wasCommitted(MapDefinition definition) {
        MapDefinition current = manager.maps.get(definition.id());
        return current != null && current.revision() == definition.revision();
    }

    public void cancelMapEditor(ServerPlayer editor) { manager.editorWorlds.cancel(editor); }

    public int cleanupMapRuntimes() {
        manager.requireWaiting();
        return manager.editorWorlds.retryDeferredCleanup();
    }

    public java.util.concurrent.CompletableFuture<Void> reloadMaps() {
        manager.requireWaiting();
        if (!canReloadMaps()) {
            throw VeiledOperationException.translated("error.veiled.map.reload_blocked_while_editing");
        }
        return manager.mapRecovery.retryMapRecovery().thenRunAsync(() -> {
        String selectedId = manager.configuration.waitingConfig().mapId();
        if (selectedId != null) {
            MapDefinition selected = manager.maps.get(selectedId);
            if (selected == null) {
                net.methanium.veiled.Veiled.LOGGER.warn("Map '{}' remains selected but unavailable", selectedId);
            } else {
                try {
                    manager.configuration.resolveGameConfig(selected, manager.configuration.waitingConfig().gameOverrides());
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.warn("Selected map '{}' has invalid settings", selectedId, failure);
                }
            }
        }
        manager.configuration.gameSettingsChanged();
        }, manager.server).copy();
    }

    public boolean canReloadMaps() {
        return !manager.mapStorage.busy() && manager.isWaitingOperational() && !manager.mapAdmin.hasActiveSessions()
            && !manager.editorWorlds.hasPendingPreparation() && !manager.editorWorlds.hasRegisteredRuntimes()
            && manager.previews.mapPreviews.isEmpty() && manager.previews.pendingPreviews.isEmpty()
            && manager.previews.deferredPreviewCleanup.isEmpty() && !manager.shutdown.hasPendingCleanup();
    }

    public boolean canDeleteMapNow() {
        return !manager.mapStorage.busy() && manager.isWaitingOperational() && !manager.mapAdmin.hasActiveSessions() && !manager.editorWorlds.hasPendingPreparation()
            && !manager.editorWorlds.hasRegisteredRuntimes() && !manager.editorWorlds.hasDeferredCleanup()
            && manager.previews.mapPreviews.isEmpty() && manager.previews.pendingPreviews.isEmpty() && manager.previews.deferredPreviewCleanup.isEmpty()
            && !manager.shutdown.hasPendingCleanup() && manager.maps.editableMaps().stream().anyMatch(map -> !map.id().equals(manager.configuration.waitingConfig().mapId())
                && !manager.maps.templateUsedByOtherMap(map.worldTemplateId(), map.id()));
    }

    public java.util.concurrent.CompletableFuture<Void> deleteMap(String id) {
        manager.requireEditableSources();
        manager.requireWaiting();
        MapDefinition map = manager.maps.requireEditable(id);
        if (manager.worldHost.artifactPins().references(map.worldTemplateId())) throw new IllegalStateException("Map artifacts are retained by a lobby release");
        if (id.equals(manager.configuration.waitingConfig().mapId())) throw VeiledOperationException.translated("error.veiled.map.select_other_before_delete");
        if (!canDeleteMapNow()) {
            throw VeiledOperationException.translated("error.veiled.map.close_editors_before_delete");
        }
        if (manager.maps.templateUsedByOtherMap(map.worldTemplateId(), id)) throw VeiledOperationException.translated("error.veiled.map.template_shared");
        if (!manager.maps.loadProblems().isEmpty()) {
            throw new IllegalStateException("Resolve map-loading problems before deleting artifacts");
        }
        String templateId = map.worldTemplateId();
        var reservation = manager.mapStorage.reserve();
        return manager.mapStorage.submit(reservation, () -> {
            if (manager.worldHost.artifactPins().references(templateId)) throw new IllegalStateException("Map artifacts are retained by a lobby release");
            if (manager.mapSaveTransactions.hasTransactionForTemplate(templateId)) throw new IllegalStateException("Resolve map-save transactions before deleting artifacts");
            var revisions = new java.util.TreeSet<Long>(manager.templateStore.revisions(templateId));
            revisions.addAll(manager.templateStore.matchVariants().revisions(templateId));
            revisions.addAll(manager.acousticArtifacts.revisions(templateId));
            revisions.addAll(manager.acousticArtifacts.navigationArtifacts().revisions(templateId));
            String quarantineId = java.util.UUID.randomUUID().toString();
            var deletion = new net.methanium.veiled.map.persistence.MapDeletionTransaction(id, templateId, revisions.stream().toList(),
                net.methanium.veiled.map.persistence.MapDeletionTransaction.Stage.PREPARED, quarantineId);
            manager.deletionTransactions.save(deletion);
            manager.maps.persistDelete(id, quarantineId);
            manager.deletionTransactions.save(new net.methanium.veiled.map.persistence.MapDeletionTransaction(id, templateId, revisions.stream().toList(),
                net.methanium.veiled.map.persistence.MapDeletionTransaction.Stage.METADATA_REMOVED, quarantineId));
            return deletion;
        }).thenComposeAsync(deletion -> {
            manager.maps.installDeleted(id);
            for (long revision : deletion.artifactRevisions()) manager.worldHost.invalidatePublishedAcoustics(templateId, revision);
            return manager.mapStorage.submit(reservation, () -> {
                if (manager.worldHost.artifactPins().references(templateId)) throw new IllegalStateException("Deleted map artifacts acquired a retention pin");
                for (long revision : deletion.artifactRevisions()) {
                    manager.templateStore.delete(templateId, revision); manager.templateStore.matchVariants().delete(templateId, revision);
                    manager.acousticArtifacts.delete(templateId, revision); manager.acousticArtifacts.navigationArtifacts().delete(templateId, revision);
                }
                manager.maps.removeDeletionQuarantine(id, deletion.quarantineId());
                manager.deletionTransactions.delete(id); return null;
            });
        }, manager.server).handleAsync((ignored, failure) -> {
            if (failure == null) return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
            return manager.mapRecovery.recoverReserved(reservation, id).<Void>handle((nothing, recoveryFailure) -> {
                if (recoveryFailure != null) failure.addSuppressed(recoveryFailure);
                throw new java.util.concurrent.CompletionException(failure);
            });
        }, manager.server).thenCompose(result -> result).whenCompleteAsync((ignored, failure) -> reservation.close(), manager.server).copy();
    }

    boolean canMigrateMapWorldNow() {
        return manager.isWaitingOperational()
            && manager.maps.hasLegacyMaps()
            && !manager.mapAdmin.hasActiveSessions()
            && !manager.editorWorlds.hasPendingPreparation()
            && !manager.editorWorlds.hasRegisteredRuntimes()
            && manager.previews.mapPreviews.isEmpty() && manager.previews.pendingPreviews.isEmpty() && manager.previews.deferredPreviewCleanup.isEmpty();
    }
}
