package net.methanium.veiled.infrastructure.world.api;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.level.ServerPlayer;

public interface EditorWorlds extends TemplateWorlds, EditorInspectionWorlds, RuntimeReleaseWorlds {
    RuntimeCreation openEditorWorld(MapDefinition map, UUID editor, PublishedMatchSource source);
    RuntimeCreation openNewEditorWorld(String templateId, UUID editor, double radius, WorldSource source);
    RuntimeCreation openForkEditorWorld(MapDefinition map, String newId, UUID editor, PublishedMatchSource source);
    RuntimeCreation openMigrationWorld(MapDefinition map, UUID administrator);
    CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor);
    default CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor, PublishedMatchSource source) {
        return CompletableFuture.failedFuture(new IllegalStateException("Immutable editor templates are unavailable"));
    }
    CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double radius);
    CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double radius, WorldSource source);
    CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition source, String newId, UUID editor);
    default CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition map, String newId, UUID editor,
            PublishedMatchSource source) {
        return CompletableFuture.failedFuture(new IllegalStateException("Immutable editor templates are unavailable"));
    }
    CompletableFuture<RuntimeMap> createMigrationWorldAsync(MapDefinition map, UUID administrator);
    CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime);
    PositionRegion finishNewEditorWorld(RuntimeMap runtime);
    WorldLocation recoveryLocation();
    void leaveScene(ServerPlayer player);
    void enterLobby(ServerPlayer player);
    void releasePreparation(RuntimeMap runtime);
}
