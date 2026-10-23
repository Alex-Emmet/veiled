package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VeiledScreenLayoutTest {
    @Test
    void diagramIsVerticallyCentered() {
        int height = 240;
        var layout = VeiledScreenLayout.calculate(320, height, false);
        double center = (layout.diagram().top() + layout.diagram().bottom()) / 2.0;
        assertEquals(height / 2.0, center);
    }

    @Test
    void bookLauncherIsCenteredInLeftHeader() {
        for (int width : new int[] {320, 640, 1280}) {
            var layout = VeiledScreenLayout.calculate(width, 240, false);
            UiRect button = layout.bookAndLettersButton();
            double buttonCenter = (button.left() + button.right()) / 2.0;
            assertEquals(width / 4.0, buttonCenter, 4.0);
        }
    }

    @Test
    void actionRailIsExcludedFromDiagramInteraction() {
        var layout = VeiledScreenLayout.calculate(320, 240, false);
        UiRect rail = layout.actionRail();
        double x = (rail.left() + rail.right()) / 2.0;
        double y = (rail.top() + rail.bottom()) / 2.0;
        assertFalse(layout.diagram().contains(x, y));
        assertFalse(layout.isDiagramInteractionPoint(x, y));
        assertTrue(layout.isDiagramInteractionPoint(layout.diagram().left(), y));
    }

    @Test void instructionsReserveSpaceWithoutCoveringSeatsOrPickers() {
        for (int[] size : new int[][] {{320, 240}, {426, 240}, {640, 360}, {854, 480}}) {
            var layout = VeiledScreenLayout.calculate(size[0], size[1], true, true);
            var instructions = layout.instructionPanel(size[0]);
            assertTrue(instructions.bottom() <= layout.diagram().top());
            assertTrue(instructions.bottom() <= layout.rolePicker().top());
            assertTrue(layout.diagram().left() >= layout.actionRail().right());
            assertTrue(layout.diagram().right() <= layout.rolePicker().left());
            assertTrue(layout.rolePicker().height() >= 84);
        }
    }

    @Test
    void pointsOutsideDiagramAreExcludedFromDiagramInteraction() {
        var layout = VeiledScreenLayout.calculate(320, 240, true);
        assertFalse(layout.isDiagramInteractionPoint(160, 24));
        UiRect picker = layout.rolePicker();
        assertFalse(layout.isDiagramInteractionPoint(picker.left(), picker.top()));
    }
}
