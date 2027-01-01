package net.methanium.veiled.client.screen.diagram;

import net.methanium.veiled.client.screen.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class PlayerDiagramLayoutTest {
    private static DiagramLayout layout(int width, int height, int seats, int slots, int self) {
        return PlayerDiagramLayout.calculate(new DiagramViewport(0, 8, width, height - 23), seats, slots, self);
    }

    @Test
    void observersStartClockwiseFromTheExecutionGap() {
        var layout = layout(480, 270, 8, 2, -1);
        var seat = layout.seats().getFirst();
        assertTrue(seat.centerX() > layout.centerX());
        assertTrue(seat.centerY() < layout.centerY());
    }

    @Test
    void theViewerSitsAtTheBottomAndTheNextSeatFollowsClockwise() {
        for (int self = 0; self < 10; self++) {
            var layout = layout(480, 270, 10, 2, self);
            var own = layout.seats().get(self);
            assertEquals(layout.centerX(), own.centerX(), 1.0e-6);
            assertTrue(layout.seats().stream().allMatch(seat -> seat.centerY() <= own.centerY() + 1.0e-6));
            assertTrue(layout.seats().get((self + 1) % 10).centerX() < own.centerX());
            assertTrue(layout.seats().get((self + 9) % 10).centerX() > own.centerX());
        }
    }

    @Test
    void executionSlotsStayCenteredAboveTheTable() {
        var layout = layout(480, 270, 15, 3, 0);
        assertEquals(layout.centerX(), layout.executionSlots().get(1).centerX(), 1.0e-6);
        assertTrue(layout.executionSlots().stream().allMatch(slot -> slot.centerY() < layout.table().top()));
    }

    @Test
    void crowdedRingsShrinkSeatsAndDropNames() {
        assertEquals(1, layout(480, 270, 16, 2, 0).scale(), 1.0e-9);
        assertTrue(layout(480, 270, 16, 2, 0).labelled());
        var crowded = layout(480, 270, 100, 10, 0);
        assertEquals(100, crowded.seats().size());
        assertEquals(10, crowded.executionSlots().size());
        assertTrue(crowded.scale() < 1);
        assertFalse(crowded.labelled());
    }

    @Test
    void largerWindowsGrowTheTableButNotTheSeats() {
        var normal = layout(480, 270, 10, 2, 0);
        var large = layout(640, 360, 10, 2, 0);
        assertEquals(normal.scale(), large.scale(), 1.0e-9);
        assertTrue(large.table().width() > normal.table().width());
        assertTrue(large.table().height() > normal.table().height());
    }

    @Test
    void everySeatFitsTheViewport() {
        for (int[] size : new int[][] {{320, 240}, {426, 240}, {480, 270}, {854, 480}, {1280, 720}}) {
            for (int seats : new int[] {1, 2, 5, 12, 20}) for (int slots : new int[] {0, 1, 3}) for (var seat : layout(size[0], size[1], seats, slots, 0).seats()) {
                assertTrue(seat.centerX() - 12 >= 0 && seat.centerX() + 12 <= size[0]);
                assertTrue(seat.centerY() - PlayerDiagramLayout.NODE_ABOVE >= 8 && seat.centerY() + 15 <= size[1] - 23);
            }
        }
    }
}
