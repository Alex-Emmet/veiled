package net.methanium.veiled.map.authoring;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import org.junit.jupiter.api.Test;

class BoundaryDraftMigrationTest {
    @Test
    void migrationChangesOnlyTheDraftAndRequiresNewArtifactCompatibility() {
        var source = historical();
        var document = new MapEditorDocument(MapDraft.from(source), source.revision(), true);
        assertEquals(BoundaryGeometryContract.V1, document.draft().boundaryContract());
        assertTrue(document.mutate(MapDraft::migrateBoundaryV2, "Administrator"));
        var migrated = document.draft().build(source.revision() + 1);
        assertEquals(BoundaryGeometryContract.V1, source.boundaryContract());
        assertEquals(BoundaryGeometryContract.V2, migrated.boundaryContract());
        assertEquals(source.revision() + 1, migrated.artifactRevision());
        assertFalse(migrated.sameGeometryAs(source));
        assertNotEquals(NavigationValidationInput.from(source).compilationFingerprint(),
            NavigationValidationInput.from(migrated).compilationFingerprint());
        var validation = new MapValidationService().validateDefinition(migrated);
        assertTrue(validation.valid(), () -> validation.issues().toString());
        assertTrue(document.dirty());
        assertTrue(document.undo());
        assertEquals(BoundaryGeometryContract.V1, document.draft().boundaryContract());
        assertFalse(document.dirty());
        assertTrue(document.redo());
        assertEquals(BoundaryGeometryContract.V2, document.draft().boundaryContract());
    }

    @Test
    void migrationRejectsLobbiesAndAlreadyIndexedDrafts() {
        var region = new PositionRegion(0, 2, 0, 0, 0, 1);
        var lobby = MapDraft.lobby("lobby", "Lobby", "lobby", new CircularPlayArea(0, 0, 10), region);
        assertThrows(IllegalArgumentException.class, lobby::migrateBoundaryV2);
        assertEquals(BoundaryGeometryContract.V1, lobby.boundaryContract());
        var draft = MapDraft.from(historical());
        draft.migrateBoundaryV2();
        assertThrows(IllegalArgumentException.class, draft::migrateBoundaryV2);
    }

    private static MapDefinition historical() {
        var marker = new PositionRegion(0, 2, 0, 0, 0, 1);
        var meeting = new PositionRegion(0, 2, 0, 0, 0, 4);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "migration", "Migration", "migration",
            new CircularPlayArea(0, 0, 10), new VerticalPlayBounds(-10, 12), marker,
            List.of(new PlayerSlot(marker, marker)), List.of(marker), GameConfigs.standard(), 5, meeting, null, 5);
    }
}
