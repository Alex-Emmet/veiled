package net.methanium.veiled.server.spatial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.validation.MapGeometryValidator;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import org.junit.jupiter.api.Test;

final class PlayerMovementPlanTest {
    @Test
    void mapOnlyCompilesAWideMatchUsingItsDeclaredContract() {
        var map = map(MapKind.MATCH, 1_000, null, BoundaryGeometryContract.V2);
        var snapshot = PlayerMovementPlan.mapOnly(map).snapshot();

        assertEquals(BoundaryGeometryContract.V2, snapshot.contract());
        BoundaryCompiler.compileSnapshot(snapshot);
        assertThrows(IllegalArgumentException.class, () -> BoundaryCompiler.forContract(BoundaryGeometryContract.V1)
            .compile(snapshot.volumes()));
    }

    @Test
    void lobbyKeepsTheLegacyContractAndRecoveryBand() {
        var map = map(MapKind.LOBBY, 20, null, BoundaryGeometryContract.V1);
        var snapshot = PlayerMovementPlan.mapOnly(map).snapshot();

        assertEquals(BoundaryGeometryContract.V1, snapshot.contract());
        var volume = snapshot.volumes().getFirst();
        assertEquals(map.playArea(), volume.geometry());
        assertEquals(new VerticalPolicy.RecoveryBand(40, 81), volume.verticalPolicy());
        assertThrows(IllegalArgumentException.class, () -> map(MapKind.LOBBY, 20, null, BoundaryGeometryContract.V2));
    }

    @Test
    void publicationValidatesTheCombinedMapMeetingAndSeatBudget() {
        var meeting = position(740);
        var legacy = map(MapKind.MATCH, 760, meeting, BoundaryGeometryContract.V1);
        var indexed = map(MapKind.MATCH, 760, meeting, BoundaryGeometryContract.V2);
        var validator = new MapGeometryValidator();

        var legacyErrors = validator.validate(legacy).issues().stream()
            .filter(issue -> issue.code().equals("map.boundary.compile")).toList();
        assertEquals(List.of("playerSlots[0].meetingSeat"), legacyErrors.stream().map(issue -> issue.path()).toList());
        assertTrue(validator.validate(indexed).issues().isEmpty());
    }

    private static MapDefinition map(MapKind kind, double radius, PositionRegion meeting, BoundaryGeometryContract contract) {
        var spawn = position(1);
        var slots = meeting == null ? List.<PlayerSlot>of() : List.of(new PlayerSlot(spawn, position(100)));
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test", new CircularPlayArea(0, 0, radius),
            new VerticalPlayBounds(40, 80), spawn, slots, List.of(), null, 1, meeting, null, 1, kind,
            SpatialMetadata.EMPTY, null, PathNetworkDefinition.EMPTY, contract.compilerVersion());
    }

    private static PositionRegion position(double radius) {
        return new PositionRegion(0, 60, 0, 0, 0, radius);
    }
}
