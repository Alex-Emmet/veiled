package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class PlayerDiagramLayoutTest {
    @Test
    void seatZeroStartsClockwiseFromExecutionGap() {
        DiagramLayout layout = PlayerDiagramLayout.calculate(0, 0, 400, 400, 8, 2);
        DiagramPoint seat = layout.seats().getFirst();
        assertTrue(seat.centerX() > layout.centerX());
        assertTrue(seat.centerY() < layout.centerY());
    }

    @Test
    void seatsShareCircleAndExecutionSlotsStayCentered() {
        DiagramLayout layout = PlayerDiagramLayout.calculate(0, 0, 400, 400, 15, 3);
        for (DiagramPoint seat : layout.seats()) {
            assertEquals(layout.radius(), Math.hypot(seat.centerX() - layout.centerX(), seat.centerY() - layout.centerY()), 1.0e-6);
        }
        assertEquals(layout.centerX(), layout.executionSlots().get(1).centerX(), 1.0e-6);
    }

    @Test
    void largeLayoutsScaleAndCustomStyleControlsDimensions() {
        DiagramLayout normal = PlayerDiagramLayout.calculate(0, 0, 240, 180, 8, 2);
        DiagramLayout large = PlayerDiagramLayout.calculate(0, 0, 240, 180, 100, 10);
        assertEquals(100, large.seats().size());
        assertEquals(10, large.executionSlots().size());
        assertTrue(large.scale() < normal.scale());

        PlayerDiagramStyle style = new PlayerDiagramStyle(Math.toRadians(90), 20, 10, 5, 2, 40, 48, 2);
        DiagramLayout custom = PlayerDiagramLayout.calculate(0, 0, 1000, 1000, 4, 1, style);
        assertEquals(20, custom.nodeSize());
        assertEquals(10, custom.faceSize());
        assertEquals(4, custom.scaledSize(4));
    }

    @Test
    void circleReservesSpaceForCenterIcon() {
        PlayerDiagramStyle style = new PlayerDiagramStyle(Math.toRadians(100), 14, 8, 4, 3, 1, 48, 2);
        DiagramLayout layout = PlayerDiagramLayout.calculate(0, 0, 1000, 1000, 4, 1, style);
        assertTrue(layout.radius() >= style.clockwiseSize() / 2 + style.centerGap() + style.nodeSize() / 2);
    }

    @Test
    void clockwiseIconUsesDiagramScale() {
        DiagramLayout large = PlayerDiagramLayout.calculate(0, 0, 1000, 1000, 8, 2);
        DiagramLayout small = PlayerDiagramLayout.calculate(0, 0, 120, 90, 20, 4);
        assertEquals(48, large.clockwiseSize());
        assertTrue(small.clockwiseSize() < large.clockwiseSize());
        assertEquals(Math.max(1, (int) Math.round(PlayerDiagramStyle.DEFAULT.clockwiseSize() * small.scale())), small.clockwiseSize());
    }
}
