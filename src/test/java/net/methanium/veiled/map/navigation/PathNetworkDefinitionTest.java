package net.methanium.veiled.map.navigation;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.authoring.MapEditorDocument;
import net.methanium.veiled.map.fixtures.MapFixtures;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PathNetworkDefinitionTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);
    private static final PathPoint START = new PathPoint(A, -0.0, 64, 0);
    private static final PathPoint JUNCTION = new PathPoint(B, 1, 64, 0);
    private static final PathPoint END = new PathPoint(C, 1, 64, 1);
    private static final PathLink IN = new PathLink(new UUID(0, 4), A, B, PathLink.Direction.FORWARD);
    private static final PathLink OUT = new PathLink(new UUID(0, 5), B, C, PathLink.Direction.BOTH);
    private static final PathNetworkDefinition ROADS = new PathNetworkDefinition(List.of(START, JUNCTION, END), List.of(IN, OUT));

    @Test void deletingJunctionRemovesItsConnectionsAndCopiesKeepIdentities() {
        var draft = MapDraft.from(MapFixtures.map("paths", 1));
        draft.setPaths(ROADS);
        var before = draft.snapshot();
        var map = draft.build(2);

        var isolated = draft.isolatedCopy();
        isolated.setPaths(isolated.paths().withoutPoint(B));
        assertEquals(List.of(START, END), isolated.paths().points());
        assertTrue(isolated.paths().links().isEmpty());
        assertEquals(ROADS, draft.paths());
        assertFalse(map.sameGeometryAs(isolated.build(2)));
        isolated.restore(before);
        assertEquals(ROADS, isolated.paths());
        assertEquals(ROADS, MapDraft.fork("fork", map).paths());
        assertEquals(ROADS, map.withArtifactRevision(1).paths());
    }

    @Test void canonicalizesInputAndRejectsBrokenConnections() {
        assertEquals(0L, Double.doubleToRawLongBits(START.x()));
        var reordered = new PathNetworkDefinition(List.of(END, JUNCTION, START),
            List.of(new PathLink(OUT.id(), C, B, OUT.direction()), IN));
        assertEquals(ROADS, reordered);
        assertEquals(PathDefinitionDigest.of(ROADS), PathDefinitionDigest.of(reordered));
        assertNotEquals(PathDefinitionDigest.of(ROADS), PathDefinitionDigest.of(new PathNetworkDefinition(
            ROADS.points(), List.of(new PathLink(IN.id(), A, B, PathLink.Direction.BOTH), OUT))));
        assertThrows(IllegalArgumentException.class, () -> ROADS.addPoint(START));
        assertThrows(IllegalArgumentException.class, () -> ROADS.addLink(new PathLink(new UUID(0, 6), C, B,
            PathLink.Direction.FORWARD)));
        assertThrows(IllegalArgumentException.class, () -> ROADS.addLink(new PathLink(new UUID(0, 7), A,
            new UUID(0, 8), PathLink.Direction.BOTH)));
        assertThrows(IllegalArgumentException.class, () -> new PathNetworkDefinition(
            List.of(START, new PathPoint(B, 0, 64, 0)), List.of(IN)));
    }

    @Test void movingRetainsIncidentLinksAndSplittingRetainsTravelDirection() {
        var moved = new PathPoint(B, 2, 64, 0);
        var withBinding = ROADS.setBinding(new DestinationKey("0".repeat(64)), List.of(B));
        var updated = withBinding.withMovedPoint(moved);
        assertEquals(moved, updated.requirePoint(B));
        assertEquals(ROADS.links(), updated.links());
        assertEquals(withBinding.destinationBindings(), updated.destinationBindings());
        assertThrows(IllegalArgumentException.class, () -> ROADS.withMovedPoint(new PathPoint(B, 0, 64, 0)));

        var inserted = new PathPoint(new UUID(0, 6), 1, 64, 0);
        var firstLinkId = new UUID(0, 7);
        var secondLinkId = new UUID(0, 8);
        var split = updated.splitLink(IN.id(), inserted, firstLinkId, secondLinkId);
        assertEquals(List.of(OUT,
            new PathLink(firstLinkId, A, inserted.id(), PathLink.Direction.FORWARD),
            new PathLink(secondLinkId, inserted.id(), B, PathLink.Direction.FORWARD)), split.links());
        assertEquals(withBinding.destinationBindings(), split.destinationBindings());
        assertThrows(IllegalArgumentException.class, () -> updated.splitLink(IN.id(), inserted, IN.id(), secondLinkId));
        assertThrows(IllegalArgumentException.class, () -> updated.splitLink(IN.id(), inserted, firstLinkId, firstLinkId));
    }

    @Test void openingAUniqueLegacyBindingRetainsItsApprovalWhenTheObjectMoves() {
        var initial = new PositionRegion(0, 64, 0, 0, 0, 1);
        var draft = MapDraft.lobby("paths", "Paths", "paths", new CircularPlayArea(0, 0, 32), initial);
        draft.setPaths(ROADS.setBinding(DestinationKey.of(initial), List.of(A)));
        var document = new MapEditorDocument(draft, 1, true);
        var binding = draft.paths().destinationBindings().getFirst();
        assertNotNull(binding.objectId());

        var moved = new PositionRegion(4, 64, 0, 0, 0, 1);
        assertTrue(document.mutate(value -> value.setDaySpawn(moved)));
        assertEquals(binding.objectId(), draft.daySpawn().objectId());
        var fork = MapDraft.fork("copy", draft.build(2)).build(1);
        assertEquals(binding.objectId(), fork.paths().destinationBindings().getFirst().objectId());
        assertEquals(DestinationKey.of(moved), NavigationValidationInput.from(fork).objectKeys().get(binding.objectId()));
    }

    @Test void installedReadersProjectHistoricalMetadataAndRequireCurrentPaths(@TempDir Path root) throws Exception {
        var draft = MapDraft.from(MapFixtures.map("paths", 1));
        draft.setPaths(ROADS);
        var map = draft.build(2);
        var store = new MapStore(root);
        store.save(map);
        store.saveDraft(draft.build(3));
        assertEquals(ROADS, store.loadAll().current().getFirst().paths());
        assertEquals(ROADS, store.loadAll().drafts().getFirst().paths());
        var installed = MapStore.readOnly(root, new MapValidationService());
        assertEquals(ROADS, installed.loadAll().current().getFirst().paths());

        var metadata = root.resolve("paths/map.json");
        var json = MapJson.create().toJsonTree(map).getAsJsonObject();
        json.remove("paths");
        Files.writeString(metadata, json.toString());
        assertTrue(installed.loadAll().current().isEmpty());
        json.addProperty("schemaVersion", 9);
        String historical = json.toString();
        Files.writeString(metadata, historical);
        var loaded = installed.loadAll().current().getFirst();
        assertEquals(MapDefinition.CURRENT_SCHEMA, loaded.schemaVersion());
        assertEquals(PathNetworkDefinition.EMPTY, loaded.paths());
        assertEquals(historical, Files.readString(metadata));
    }
}
