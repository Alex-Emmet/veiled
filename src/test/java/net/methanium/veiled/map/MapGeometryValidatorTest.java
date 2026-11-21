package net.methanium.veiled.map;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.map.validation.MapGeometryValidator;

final class MapGeometryValidatorTest {
    private final MapGeometryValidator validator = new MapGeometryValidator();

    @Test
    void explicitSlotOrderIsNotRejectedByCoordinates() {
        MapDefinition irregular = map(List.of(region(10, -10), region(-10, 10), region(10, 10), region(-10, -10)),
            List.of(region(0, -15)));
        assertFalse(validator.validate(irregular).issues().stream()
            .anyMatch(issue -> issue.code().startsWith("map.seat_order.")));
    }

    @Test
    void seatOnExecutionDirectionIsAllowedAndCrossOverlapIsReported() {
        assertFalse(hasIssue(map(List.of(region(0, -10), region(10, 0), region(0, 10), region(-10, 0)),
            List.of(region(0, -15))), "map.seat_order.on_execution_direction"));
        assertTrue(hasIssue(map(List.of(region(10, -10), region(10, 10), region(-10, 10), region(-10, -10)),
            List.of(region(10, -10))), "map.position.seat_execution_overlap"));
    }

    @Test
    void overlapWarningsIdentifyBothMarkerPaths() {
        var report = validator.validate(map(
            List.of(region(10, -10), region(10, 10), region(-10, 10), region(-10, -10)),
            List.of(region(10, -10))));

        assertTrue(report.issues().stream().anyMatch(issue ->
            issue.path().equals("playerSlots[0].meetingSeat")));
        assertTrue(report.issues().stream().anyMatch(issue ->
            issue.path().equals("executionPositions[0]")));
    }

    @Test void publicationRejectsCompilerBudgetAndInsufficientSpawnClearance() {
        for (double radius : new double[] { 1_000_000, .4 }) {
            var spawn = new PositionRegion(0, 64, 0, 0, 0, .2);
            var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
                new CircularPlayArea(0, 0, radius), spawn, List.of(), List.of(),
                net.methanium.veiled.config.model.GameConfigs.standard(), 1);
            String expected = radius < 1 ? "map.boundary.clearance" : "map.boundary.compile";
            assertTrue(hasIssue(map, expected));
        }
    }

    private boolean hasIssue(MapDefinition map, String code) {
        return validator.validate(map).issues().stream().anyMatch(issue -> issue.code().equals(code));
    }

    @Test void everyMarkerMustFitTheVerticalRangeIncludingTolerance() {
        var outside = new PositionRegion(0, 100, 0, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
            new CircularPlayArea(0, 0, 50), new VerticalPlayBounds(50, 70), outside,
            List.of(new PlayerSlot(outside, outside)), List.of(outside),
            net.methanium.veiled.config.model.GameConfigs.standard(), 1, outside);
        var paths = validator.validate(map).issues().stream()
            .filter(issue -> issue.code().equals("map.position.outside_vertical_bounds"))
            .map(issue -> issue.path()).toList();
        org.junit.jupiter.api.Assertions.assertEquals(List.of("daySpawn", "meetingArea", "playerSlots[0].house",
            "playerSlots[0].meetingSeat", "executionPositions[0]"), paths);
    }

    private static MapDefinition map(List<PositionRegion> seats, List<PositionRegion> executions) {
        List<PlayerSlot> slots = seats.stream().map(seat -> new PlayerSlot(seat, seat)).toList();
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "minecraft:overworld",
            new CircularPlayArea(0, 0, 50), region(0, 0), slots, executions,
            net.methanium.veiled.config.model.GameConfigs.standard(), 1);
    }

    private static PositionRegion region(double x, double z) {
        return new PositionRegion(x, 64, z, 0, 0, 1);
    }
}
