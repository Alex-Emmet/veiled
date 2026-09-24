package net.methanium.veiled.map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.map.validation.MapGeometryValidator;

final class MapGeometryValidatorTest {
    private final MapGeometryValidator validator = new MapGeometryValidator();

    @Test
    void acceptsClockwiseOrderAndRejectsSwappedSeats() {
        assertFalse(hasIssue(map(List.of(region(10, -10), region(10, 10), region(-10, 10), region(-10, -10)),
            List.of(region(0, -15))), "map.seat_order.not_clockwise"));
        assertTrue(hasIssue(map(List.of(region(10, -10), region(-10, 10), region(10, 10), region(-10, -10)),
            List.of(region(0, -15))), "map.seat_order.not_clockwise"));
    }

    @Test
    void rejectsSeatOnExecutionDirectionAndReportsCrossOverlap() {
        assertTrue(hasIssue(map(List.of(region(0, -10), region(10, 0), region(0, 10), region(-10, 0)),
            List.of(region(0, -15))), "map.seat_order.on_execution_direction"));
        assertTrue(hasIssue(map(List.of(region(10, -10), region(10, 10), region(-10, 10), region(-10, -10)),
            List.of(region(10, -10))), "map.position.overlap"));
    }

    private boolean hasIssue(MapDefinition map, String code) {
        return validator.validate(map).issues().stream().anyMatch(issue -> issue.code().equals(code));
    }

    private static MapDefinition map(List<PositionRegion> seats, List<PositionRegion> executions) {
        List<PlayerSlot> slots = seats.stream().map(seat -> new PlayerSlot(seat, seat)).toList();
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "minecraft:overworld",
            new CircularPlayArea(0, 0, 50), region(0, 0), region(0, 0), slots, executions, 1);
    }

    private static PositionRegion region(double x, double z) {
        return new PositionRegion(x, 64, z, 0, 0, 1);
    }
}
