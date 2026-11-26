package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.fixtures.MapFixtures;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationProfile;
import net.methanium.veiled.map.publication.PublicationRequirements;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.map.spatial.*;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import net.methanium.veiled.infrastructure.world.WorldState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class SpatialMapTest {
    @TempDir Path root;

    private static MapDraft lobby() {
        return MapDraft.lobby("lobby", "Lobby", "lobby", new CircularPlayArea(0, 0, 32),
            new PositionRegion(0, 64, 0, 0, 0, 1));
    }

    @Test void lobbyPublishesWithoutMatchMetadataAndRoundTrips() throws Exception {
        var draft = lobby();
        var location = new NamedLocation("reference", "lobby.reference", new PositionRegion(5, 64, 0, 0, 0, 1));
        draft.putLocation(location);
        draft.putTriggerVolume(new TriggerVolume("reference.area", 4, 63, -1, 6, 66, 1));
        var map = draft.build(1);
        var validation = new MapValidationService();
        assertTrue(validation.validateDefinition(map).valid());
        assertFalse(validation.validateMatch(map, 0, map.gameDefaults(), WorldState.AVAILABLE).valid());
        var store = new MapStore(root);
        store.save(map);
        assertEquals(map, store.loadAll().current().getFirst());
        assertEquals(List.of(map.daySpawn(), map.spatial().locations().getFirst().target()), SpatialDestinations.required(map));
        assertEquals(MapKind.LOBBY, map.withArtifactRevision(1).kind());
    }

    @Test void migrationAddsFieldsBeforeIntermediateLegacyDeserialization() {
        for (int schema : List.of(2, 4, 5, 6, 7, 8)) {
            var json = MapJson.create().toJsonTree(MapFixtures.map("legacy", 1)).getAsJsonObject();
            json.addProperty("schemaVersion", schema);
            json.remove("kind");
            json.remove("spatial");
            if (schema <= 4) json.remove("verticalBounds");
            var migrated = MapStore.migrate(json);
            assertEquals(MapKind.MATCH, migrated.kind());
            assertEquals(SpatialMetadata.EMPTY, migrated.spatial());
            assertEquals(MapDefinition.CURRENT_SCHEMA, migrated.schemaVersion());
            assertNotNull(migrated.verticalBounds());
        }
    }

    @Test void historicalPathSourceProjectsEmptyBindingsAndCurrentSourceRequiresThem() throws Exception {
        var draft = lobby();
        var spawn = draft.daySpawn();
        var marker = new net.methanium.veiled.map.navigation.PathPoint(new java.util.UUID(0, 1), spawn.x(), spawn.y(), spawn.z());
        var unbound = new net.methanium.veiled.map.navigation.PathNetworkDefinition(List.of(marker), List.of());
        var paths = unbound.setBinding(net.methanium.veiled.map.navigation.DestinationKey.of(spawn), List.of(marker.id()));
        draft.setPaths(paths);
        var json = MapJson.create().toJsonTree(draft.build(1)).getAsJsonObject();
        assertEquals(paths, MapStore.decodeInstalled(json).paths());
        json.getAsJsonObject("paths").remove("destinationBindings");
        assertThrows(RuntimeException.class, () -> MapStore.migrate(json.deepCopy()));
        json.addProperty("schemaVersion", 10);
        assertEquals(unbound, MapStore.migrate(json.deepCopy()).paths());
        assertEquals(unbound, MapStore.decodeInstalled(json).paths());
    }

    @Test void currentSchemaRequiresExplicitKindAndSpatialData() {
        var json = MapJson.create().toJsonTree(lobby().build(1)).getAsJsonObject();
        json.remove("kind");
        assertThrows(RuntimeException.class, () -> MapStore.migrate(json));
        var missingSpatial = MapJson.create().toJsonTree(lobby().build(1)).getAsJsonObject();
        missingSpatial.remove("spatial");
        assertThrows(RuntimeException.class, () -> MapStore.migrate(missingSpatial));
    }

    @Test void undoRedoForkAndIsolatedCopiesPreserveSpatialDataAndKind() {
        var draft = lobby();
        var document = new MapEditorDocument(draft);
        var location = new NamedLocation("reference", "lobby.reference", draft.daySpawn());
        document.mutate(value -> value.putLocation(location));
        assertTrue(document.dirty());
        assertTrue(document.undo());
        assertEquals(SpatialMetadata.EMPTY, draft.spatial());
        assertFalse(document.dirty());
        assertTrue(document.redo());
        var map = draft.build(1);
        assertEquals(map, MapDraft.from(map).build(1));
        assertEquals(draft.snapshot(), draft.isolatedCopy().snapshot());
        assertEquals(draft.snapshot(), MapDraft.fork("copy", map).snapshot());
        assertEquals(MapKind.LOBBY, draft.kind());
        assertThrows(IllegalStateException.class, draft::addPlayerSlot);
        assertThrows(IllegalStateException.class, () -> draft.setGameDefaults(map.gameDefaults()));
        assertThrows(IllegalArgumentException.class, () -> draft.restore(MapDraft.from(MapFixtures.map("match", 1)).snapshot()));
    }

    @Test void compilationEquivalenceTracksDestinationsButNotLabelsOrTriggers() {
        var draft = lobby();
        draft.putLocation(new NamedLocation("reference", "old.label", draft.daySpawn()));
        var before = draft.build(1);
        draft.putLocation(new NamedLocation("reference", "new.label", draft.daySpawn()));
        assertEquals(before.spatial().locations().getFirst().target().objectId(),
            draft.spatial().locations().getFirst().target().objectId());
        draft.putTriggerVolume(new TriggerVolume("area", 0, 63, 0, 2, 66, 2));
        assertTrue(before.sameGeometryAs(draft.build(2)));
        draft.putLocation(new NamedLocation("reference", "new.label", new PositionRegion(5, 64, 0, 0, 0, 1)));
        assertFalse(before.sameGeometryAs(draft.build(2)));
        assertFalse(before.sameGeometryAs(MapFixtures.map("lobby", 1)));
    }

    @Test void completeLocationAndTriggerExtentsMustFitBounds() {
        var draft = lobby();
        draft.putLocation(new NamedLocation("outside", "lobby.outside", new PositionRegion(31.5, 64, 0, 0, 0, 1)));
        draft.putTriggerVolume(new TriggerVolume("too_high", 0, 64, 0, 1, 100, 1));
        var issues = new MapValidationService().validateDefinition(draft.build(1)).issues();
        assertTrue(issues.stream().anyMatch(issue -> issue.path().equals("spatial.locations[outside].target")));
        assertTrue(issues.stream().anyMatch(issue -> issue.path().equals("spatial.triggerVolumes[too_high]")));
    }

    @Test void matchStillRequiresItsExistingMetadataAndLobbyRequiresNavigation() {
        var incompleteMatch = new MapDraft("match", "Match", "match", new CircularPlayArea(0, 0, 32), lobby().daySpawn()).build(1);
        assertFalse(new MapValidationService().validateDefinition(incompleteMatch).valid());
        assertEquals(NavigationPublicationMode.REQUIRED, PublicationProfile.LOBBY.navigationMode(NavigationPublicationMode.DISABLED));
        assertThrows(IllegalArgumentException.class, () -> PublicationProfile.LOBBY.requirements(false));
        assertEquals(new PublicationRequirements(true, true, true), PublicationProfile.LOBBY.requirements(true));
        assertEquals(NavigationPublicationMode.OPTIONAL, PublicationProfile.MATCH.navigationMode(NavigationPublicationMode.OPTIONAL));
    }

    @Test void concaveBoundsRejectVolumeCrossingAnIndentation() {
        var draft = lobby();
        draft.setPlayArea(new PolygonArea(List.of(
            new net.methanium.veiled.map.cartography.model.MapPoint(-10, -10),
            new net.methanium.veiled.map.cartography.model.MapPoint(10, -10),
            new net.methanium.veiled.map.cartography.model.MapPoint(10, 10),
            new net.methanium.veiled.map.cartography.model.MapPoint(2, 10),
            new net.methanium.veiled.map.cartography.model.MapPoint(2, 0),
            new net.methanium.veiled.map.cartography.model.MapPoint(-2, 0),
            new net.methanium.veiled.map.cartography.model.MapPoint(-2, 10),
            new net.methanium.veiled.map.cartography.model.MapPoint(-10, 10))));
        draft.putTriggerVolume(new TriggerVolume("crossing", -5, 63, -5, 5, 66, 5));
        assertTrue(new MapValidationService().validateDefinition(draft.build(1)).issues().stream()
            .anyMatch(issue -> issue.path().equals("spatial.triggerVolumes[crossing]")));
    }

    @Test void currentLobbyMustNotSynthesizeItsCompatibilityConfiguration() {
        var json = MapJson.create().toJsonTree(lobby().build(1)).getAsJsonObject();
        json.remove("gameDefaults");
        assertThrows(RuntimeException.class, () -> MapStore.migrate(json));
    }

    @Test void spatialIdsAndHalfOpenBoundsAreStable() {
        var volume = new TriggerVolume("area", 0, 0, 0, 1, 1, 1);
        assertTrue(volume.contains(0, 0, 0));
        assertFalse(volume.contains(1, 0, 0));
        assertFalse(volume.contains(0, 1, 0));
        assertFalse(volume.contains(0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new TriggerVolume("bad id", 0, 0, 0, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new TriggerVolume("area", 0, 0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new TriggerVolume("area", Double.NaN, 0, 0, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new SpatialMetadata(List.of(), List.of(volume, volume)));
    }
}
