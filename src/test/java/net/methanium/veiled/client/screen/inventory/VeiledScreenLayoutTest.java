package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.diagram.DiagramTestAccess;

import net.methanium.veiled.client.screen.widgets.UiRect;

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
        assertFalse(layout.isDiagramInteractionPoint(x, y));
        assertTrue(layout.isDiagramInteractionPoint(160, 120));
    }

    @Test void viewportRemainsCenteredAndUnchangedDuringEveryInteraction() {
        for (int[] size : new int[][] {{320, 240}, {426, 240}, {641, 361}, {854, 480}, {1280, 720}}) {
            var idle = VeiledScreenLayout.calculate(size[0], size[1], false, false);
            for (boolean picker : new boolean[] {false, true}) {
                for (boolean action : new boolean[] {false, true}) {
                    var layout = VeiledScreenLayout.calculate(size[0], size[1], picker, action);
                    assertEquals(idle.diagram(), layout.diagram());
                    var viewport = layout.diagram();
                    assertEquals(size[0] / 2.0, (viewport.left() + viewport.right()) / 2.0);
                    assertEquals(size[1] / 2.0, (viewport.top() + viewport.bottom()) / 2.0);
                    assertTrue(viewport.right() > viewport.left());
                    assertTrue(viewport.bottom() > viewport.top());
                    var circle = DiagramTestAccess.center(viewport);
                    assertEquals(size[0] / 2.0, circle.centerX());
                    assertEquals(size[1] / 2.0, circle.centerY());
                    if (!layout.compact()) {
                        assertTrue(viewport.left() > layout.actionRail().right());
                        assertTrue(viewport.right() < layout.rolePicker().left());
                    }
                }
            }
        }
    }

    @Test void narrowLayoutsCollapseTheRailBeforeComputingTheViewport() {
        var layout = VeiledScreenLayout.calculate(320, 240, false);
        assertTrue(layout.compact());
        assertEquals(20, layout.actionRail().height());
        assertTrue(layout.diagram().right() - layout.diagram().left() >= 160);
    }

    @Test
    void pointsOutsideDiagramAreExcludedFromDiagramInteraction() {
        var layout = VeiledScreenLayout.calculate(320, 240, true);
        assertFalse(layout.isDiagramInteractionPoint(160, 24));
        UiRect picker = layout.rolePicker();
        assertFalse(layout.isDiagramInteractionPoint(picker.left(), picker.top()));
    }
}
