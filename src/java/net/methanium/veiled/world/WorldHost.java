package net.methanium.veiled.world;

import java.util.UUID;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.RuntimeMap;
import net.methanium.veiled.game.MatchId;

public interface WorldHost {
    WorldLocation lobby();
    WorldState templateState(MapDefinition map);
    RuntimeMap createMatchWorld(MapDefinition map, MatchId matchId);
    RuntimeMap createEditorWorld(MapDefinition map, UUID editor);
    RuntimeMap createPreviewWorld(MapDefinition map, UUID viewer);
    RuntimeMap createNewEditorWorld(String templateId, UUID editor, WorldSource source);
    void publishEditorWorld(RuntimeMap editorWorld, MapDefinition definition);
    default void discardPublishedRevision(MapDefinition definition) {
        throw new UnsupportedOperationException("Template revision rollback is not implemented");
    }
    void release(RuntimeMap runtimeMap);
}
