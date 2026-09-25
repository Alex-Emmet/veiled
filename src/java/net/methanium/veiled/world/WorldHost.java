package net.methanium.veiled.world;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.game.MatchId;

public interface WorldHost {
    WorldLocation lobby();
    WorldState templateState(MapDefinition map);
    CompletableFuture<RuntimeMap> createMatchWorld(MapDefinition map, MatchId matchId);
    CompletableFuture<RuntimeMap> createEditorWorld(MapDefinition map, UUID editor);
    CompletableFuture<RuntimeMap> createNewEditorWorld(String templateId, UUID editor);
    CompletableFuture<Void> publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition);
    CompletableFuture<Void> release(RuntimeMap runtimeMap);
}
