package net.methanium.veiled.infrastructure.world.api;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.runtime.RuntimeMap;
import net.minecraft.server.level.ServerPlayer;

public interface EditorWorlds extends TemplateWorlds, EditorInspectionWorlds {
    CompletableFuture<RuntimeMap> createEditorWorldAsync(MapDefinition map, UUID editor);
    CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double radius);
    CompletableFuture<RuntimeMap> createNewEditorWorldAsync(String templateId, UUID editor, double radius, WorldSource source);
    CompletableFuture<RuntimeMap> createForkEditorWorldAsync(MapDefinition source, String newId, UUID editor);
    CompletableFuture<RuntimeMap> createMigrationWorldAsync(MapDefinition map, UUID administrator);
    CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime);
    PositionRegion finishNewEditorWorld(RuntimeMap runtime);
    WorldLocation recoveryLocation();
    void leaveScene(ServerPlayer player);
    void enterLobby(ServerPlayer player);
    void releasePreparation(RuntimeMap runtime);
    void release(RuntimeMap runtime);
}
