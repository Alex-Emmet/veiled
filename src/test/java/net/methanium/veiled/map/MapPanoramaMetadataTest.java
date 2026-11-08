package net.methanium.veiled.map;

import net.methanium.veiled.hosting.catalogue.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapPanoramaMetadataTest {
    @Test void copiesAndHistoryPreservePresentationWithoutChangingGeometry() {
        var source = MapStoreTest.map("original", 7);
        var ref = new MapPanoramaRef("a".repeat(64), 450);
        var draft = MapDraft.from(source); draft.setPanorama(ref);
        var definition = draft.build(8).withArtifactRevision(7);
        assertTrue(definition.sameGeometryAs(source));
        assertEquals(ref, MapDraft.from(definition).panorama());
        assertEquals(ref, MapDraft.fork("fork", definition).panorama());
        assertEquals(ref, draft.isolatedCopy().build(8).panorama());
        var document = new MapEditorDocument(draft);
        assertTrue(document.mutate(candidate -> candidate.setPanorama(null), "Editor"));
        assertNull(document.draft().panorama());
        assertTrue(document.undo()); assertEquals(ref, document.draft().panorama());
        assertTrue(document.redo()); assertNull(document.draft().panorama());
        assertEquals(definition, MapJson.create().fromJson(MapJson.create().toJson(definition), MapDefinition.class));
    }

    @Test void oldMatchAndLobbyDocumentsHaveNoPanoramaAndPresentMalformedReferencesFail() throws Exception {
        var json = MapJson.create().toJsonTree(MapStoreTest.map("map", 7)).getAsJsonObject();
        assertNull(MapStore.migrate(json.deepCopy()).panorama());
        var lobby = MapDraft.lobby("lobby", "Lobby", "lobby", new CircularPlayArea(0, 0, 10), new PositionRegion(0, 100, 0, 0, 0, 1)).build(1);
        assertNull(MapStore.migrate(MapJson.create().toJsonTree(lobby).getAsJsonObject()).panorama());
        var invalid = new com.google.gson.JsonObject(); invalid.addProperty("contentDigest", "a".repeat(64));
        json.add("panorama", invalid);
        assertThrows(com.google.gson.JsonParseException.class, () -> MapStore.migrate(json));
    }
}
