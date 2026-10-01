package net.methanium.veiled.client.screen;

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
        int contentBottom = HotbarLayout.chromeTop(height) - RoleBookLayout.HOTBAR_GAP;
        assertTrue(layout.letterArea().bottom() <= contentBottom);
        assertTrue(layout.book().bottom() <= contentBottom);
    }
}
