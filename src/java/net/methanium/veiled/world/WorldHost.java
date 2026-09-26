package net.methanium.veiled.world;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.game.MatchId;

public interface WorldHost {
    WorldLocation lobby();
    WorldState templateState(MapDefinition map);
    RuntimeMap createMatchWorld(MapDefinition map, MatchId matchId);
    RuntimeMap createEditorWorld(MapDefinition map, UUID editor);
    RuntimeMap createPreviewWorld(MapDefinition map, UUID viewer);
    RuntimeMap createNewEditorWorld(String templateId, UUID editor, double initialRadius);
    RuntimeMap createNewEditorWorldFrom(String templateId, UUID editor, double initialRadius, WorldSource source);
    RuntimeMap createForkEditorWorld(MapDefinition source, String newId, UUID editor);
    RuntimeMap createMigrationWorld(MapDefinition legacyMap, UUID administrator);
    CompletableFuture<Void> prepareEditorWorld(RuntimeMap runtime);
    PositionRegion finishNewEditorWorld(RuntimeMap runtime);
    CompletableFuture<Void> prepareMatchWorld(RuntimeMap runtime);
    CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime);
    void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition);
    void discardPublishedRevision(MapDefinition definition);
    void release(RuntimeMap runtimeMap);
    void pruneTemplateHistory(java.util.Collection<MapDefinition> liveDefinitions, int retainedUnreferencedRevisions);
}
