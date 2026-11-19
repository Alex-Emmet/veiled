package net.methanium.veiled.client.screen.setup.roster;


import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class RosterSetupLayoutTest {
    @Test
    void heightBreakpointKeepsRoleRowsVisible() {
        for (int width : new int[] {320, 639, 640}) {
            for (int height = 299; height <= 302; height++) {
                int columns = width >= 640 ? 4 : 2;
                int rows = (5 + columns - 1) / columns;
                int top = 92 + rows * RosterSetupScreen.archetypeRowHeight(width, height, 5);
                assertTrue(RosterSetupScreen.visibleRoleRows(height, top) >= 3,
                    width + "x" + height);
            }
        }
    }

    @Test
    void tallerHeadersRequireEnoughSpaceForTheList() {
        assertEquals(22, RosterSetupScreen.archetypeRowHeight(320, 345, 5));
        assertEquals(36, RosterSetupScreen.archetypeRowHeight(320, 346, 5));
        assertEquals(3, RosterSetupScreen.visibleRoleRows(346, 200));
    }
}
