package net.methanium.veiled.world;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.RuntimeMap;

public interface WorldHost {
    WorldLocation lobby();
    WorldState templateState(MapDefinition map);
    CompletableFuture<RuntimeMap> createMatchWorld(MapDefinition map);
    CompletableFuture<RuntimeMap> createEditorWorld(MapDefinition map, UUID editor);
    CompletableFuture<Void> publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition);
    CompletableFuture<Void> release(RuntimeMap runtimeMap);
}
