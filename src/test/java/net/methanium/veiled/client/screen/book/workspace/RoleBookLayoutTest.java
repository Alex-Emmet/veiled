package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.inventory.HotbarInventoryScreen;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RoleBookLayoutTest {
    @Test
    void markersHaveRoomAboveHeightConstrainedBook() {
        var layout = RoleBookLayout.calculate(1200, 240);
        assertTrue(layout.book().top() - RoleBookMarkerRenderer.TOP_RENDER_OVERHANG >= 0);
    }

    @Test
    void lettersAndBookStopAboveHotbar() {
        int height = 240;
        var layout = RoleBookLayout.calculate(320, height);
        int contentBottom = HotbarInventoryScreen.chromeBounds(320, height, net.minecraft.world.entity.HumanoidArm.RIGHT).top() - RoleBookLayout.HOTBAR_GAP;
        assertTrue(layout.letterArea().bottom() <= contentBottom);
        assertTrue(layout.book().bottom() <= contentBottom);
    }

    @Test
    void embeddedBookHasUsablePagesAndMarkersAtMinimumBodyHeight() {
        var layout = RoleBookLayout.calculateInBody(320, 120);
        assertTrue(layout.book().top() - RoleBookMarkerRenderer.TOP_RENDER_OVERHANG >= 0);
        assertTrue(layout.book().bottom() <= 112);
        assertTrue(layout.letterArea().bottom() <= 112);
        for (var page : new UiRect[] {layout.leftPage(), layout.rightPage()}) {
            assertTrue(page.width() >= 2 * RoleBookLayout.PAGE_BUTTON_SIZE);
            assertTrue(layout.navigation(page, false).top() >= page.top());
            assertTrue(layout.navigation(page, true).bottom() <= page.bottom());
        }
        assertTrue(layout.leftBody().height() >= 9);
        assertTrue(layout.rightBody().height() >= 9);
    }
}
