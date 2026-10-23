package net.methanium.veiled.server;

import java.util.Map;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.GameConfigResolver;
import net.methanium.veiled.config.GameConfigValidator;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.map.MapDefinition;
import net.minecraft.server.level.ServerPlayer;


final class MapOperationsCoordinator {
    private final GameManager manager;

    MapOperationsCoordinator(GameManager manager) { this.manager = manager; }

    boolean hasUsableMapWorld(MapDefinition map) {
        return !net.methanium.veiled.map.MapDefinitionMigration.isLegacyWorldReference(map)
            && manager.worldHost.templateState(map) == net.methanium.veiled.world.WorldState.AVAILABLE;
    }

    boolean canOpenMapEditor(MapDefinition map) {
        return hasUsableMapWorld(map);
    }

    boolean hasDeferredMapCleanup() {
        return manager.editorWorlds.hasDeferredCleanup();
    }

    void setMapGameDefault(ServerPlayer admin, GameSettingKey key, String raw) {
        applyMapGameDefaults(admin, java.util.Map.of(key, raw));
    }

    void setMapGameDefault(ServerPlayer admin, String id, String raw) {
        var draft = manager.mapAdmin.draft(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        var definition = net.methanium.veiled.config.GameSettingCatalog.require(id);
        GameConfig updated = definition.set(draft.gameDefaults(), raw);
        if (draft.id().equals(manager.configuration.waitingConfig.mapId())) {
            GameConfigValidator.validate(GameConfigResolver.resolve(updated, manager.configuration.waitingConfig.gameOverrides()));
        }
        manager.mapAdmin.setGameDefaults(admin, updated);
    }

    void applyMapGameDefaults(ServerPlayer admin, java.util.Map<GameSettingKey, String> changes) {
        var draft = manager.mapAdmin.draft(admin.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        GameConfig updated = net.methanium.veiled.config.GameConfigEditor.apply(draft.gameDefaults(), changes);
        if (draft.id().equals(manager.configuration.waitingConfig.mapId())) {
            GameConfigValidator.validate(GameConfigResolver.resolve(updated, manager.configuration.waitingConfig.gameOverrides()));
        }
        manager.mapAdmin.setGameDefaults(admin, updated);
    }

    void openMapEditor(ServerPlayer editor, String mapId) {
        requireNoMapPreview(editor);
        manager.editorWorlds.open(editor, mapId);
    }

    void migrateLegacyMap(ServerPlayer administrator, String mapId) {
        requireMapMigrationAvailable();
        manager.editorWorlds.migrateLegacy(administrator, mapId);
    }

    void requireMapMigrationAvailable() {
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

    void createMapEditor(ServerPlayer editor, String mapId, double radius) {
        requireNoMapPreview(editor);
        manager.editorWorlds.create(editor, mapId, radius);
    }

    void importMapEditor(ServerPlayer editor, String mapId, String directory, double radius) {
        requireNoMapPreview(editor);
        java.nio.file.Path path = java.nio.file.Path.of(directory);
        if (path.isAbsolute() || path.normalize().startsWith("..")) {
            throw new IllegalArgumentException("Use a world directory inside the server folder");
        }
        manager.editorWorlds.create(editor, mapId, radius,
            new net.methanium.veiled.world.WorldSource.Directory(path, "minecraft:overworld"));
    }

    void cloneMapEditor(ServerPlayer editor, String mapId, String dimension, double radius) {
        requireNoMapPreview(editor);
        manager.editorWorlds.create(editor, mapId, radius, new net.methanium.veiled.world.WorldSource.ExistingLevel(dimension));
    }

    void forkMap(ServerPlayer editor, String sourceId, String targetId) {
        requireNoMapPreview(editor);
        manager.editorWorlds.cloneMap(editor, sourceId, targetId);
    }

    java.util.concurrent.CompletableFuture<Void> saveMapEditor(ServerPlayer editor) {
        MapDefinition definition = manager.mapAdmin.prepareSave(editor);
        boolean selected = definition.id().equals(manager.configuration.waitingConfig.mapId());
        if (selected) manager.configuration.resolveGameConfig(definition, manager.configuration.waitingConfig.gameOverrides());
        return manager.editorWorlds.checkpoint(editor, definition).whenComplete((ignored, failure) -> {
            if (selected && wasCommitted(definition)) manager.configuration.gameSettingsChanged();
        });
    }

    java.util.concurrent.CompletableFuture<Void> saveMapDraft(ServerPlayer editor) {
        return manager.editorWorlds.checkpointDraft(editor, manager.mapAdmin.prepareDraftSave(editor));
    }

    java.util.concurrent.CompletableFuture<Void> saveDraftAndExitMapEditor(ServerPlayer editor) {
        return manager.editorWorlds.checkpointDraftAndExit(editor, manager.mapAdmin.prepareDraftSave(editor));
    }

    void exitMapEditor(ServerPlayer editor) {
        var workspace = manager.mapAdmin.workspaceFor(editor.getUUID());
        workspace.requireEditable();
        if (manager.mapAdmin.status(editor.getUUID()).dirty())
            throw VeiledOperationException.translated("error.veiled.map.editor_unsaved_changes");
        manager.editorWorlds.cancel(editor);
    }

    java.util.concurrent.CompletableFuture<Void> saveAndExitMapEditor(ServerPlayer editor) {
        MapDefinition definition = manager.mapAdmin.prepareSave(editor);
        boolean selected = definition.id().equals(manager.configuration.waitingConfig.mapId());
        if (selected) manager.configuration.resolveGameConfig(definition, manager.configuration.waitingConfig.gameOverrides());
        return manager.editorWorlds.saveAndExitPrepared(editor, definition).whenComplete((ignored, failure) -> {
            if (selected && wasCommitted(definition)) manager.configuration.gameSettingsChanged();
        });
    }

    boolean wasCommitted(MapDefinition definition) {
        MapDefinition current = manager.maps.get(definition.id());
        return current != null && current.revision() == definition.revision();
    }

    void cancelMapEditor(ServerPlayer editor) { manager.editorWorlds.cancel(editor); }

    int cleanupMapRuntimes() {
        manager.requireWaiting();
        return manager.editorWorlds.retryDeferredCleanup();
    }

    void reloadMaps() {
        manager.requireWaiting();
        if (!canReloadMaps()) {
            throw VeiledOperationException.translated("error.veiled.map.reload_blocked_while_editing");
        }
        manager.maps.reload();
        if (manager.configuration.waitingConfig.mapId() != null) {
            manager.configuration.resolveGameConfig(manager.maps.require(manager.configuration.waitingConfig.mapId()), manager.configuration.waitingConfig.gameOverrides());
            manager.configuration.gameSettingsChanged();
        }
    }

    boolean canReloadMaps() {
        return manager.isWaitingOperational() && !manager.mapAdmin.hasActiveSessions()
            && !manager.editorWorlds.hasPendingPreparation() && !manager.editorWorlds.hasRegisteredRuntimes()
            && manager.previews.mapPreviews.isEmpty() && manager.previews.pendingPreviews.isEmpty()
            && manager.previews.deferredPreviewCleanup.isEmpty() && !manager.shutdown.hasPendingCleanup();
    }

    boolean canDeleteMapNow() {
        return manager.isWaitingOperational() && !manager.mapAdmin.hasActiveSessions() && !manager.editorWorlds.hasPendingPreparation()
            && !manager.editorWorlds.hasRegisteredRuntimes() && !manager.editorWorlds.hasDeferredCleanup()
            && manager.previews.mapPreviews.isEmpty() && manager.previews.pendingPreviews.isEmpty() && manager.previews.deferredPreviewCleanup.isEmpty()
            && !manager.shutdown.hasPendingCleanup() && manager.maps.editableMaps().stream().anyMatch(map -> !map.id().equals(manager.configuration.waitingConfig.mapId())
                && !manager.maps.templateUsedByOtherMap(map.worldTemplateId(), map.id()));
    }

    void deleteMap(String id) {
        manager.requireWaiting();
        MapDefinition map = manager.maps.requireEditable(id);
        if (id.equals(manager.configuration.waitingConfig.mapId())) throw VeiledOperationException.translated("error.veiled.map.select_other_before_delete");
        if (!canDeleteMapNow()) {
            throw VeiledOperationException.translated("error.veiled.map.close_editors_before_delete");
        }
        if (manager.maps.templateUsedByOtherMap(map.worldTemplateId(), id)) throw VeiledOperationException.translated("error.veiled.map.template_shared");
        for (long revision : manager.templateStore.revisions(map.worldTemplateId())) {
            manager.templateStore.delete(map.worldTemplateId(), revision);
            manager.acousticArtifacts.delete(map.worldTemplateId(), revision);
            manager.worldHost.invalidatePublishedAcoustics(map.worldTemplateId(), revision);
        }
        manager.maps.delete(id);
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
