package net.methanium.veiled.client.editor.navigation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PathEditorInputTest {
    @Test
    void twoPressesWithAReleaseBetweenTicksProduceTwoEdits() {
        var button = new OwnedPress();
        assertTrue(button.press(true));
        assertFalse(button.press(true));
        button.release();
        assertTrue(button.press(true));
    }

    @Test
    void adoptedPressStaysOwnedUntilReleaseWithoutProducingAnEdit() {
        var button = new OwnedPress();
        button.press(false);
        button.adopt(true);
        assertFalse(button.press(true));
        assertTrue(button.suppress(false));

        button.release();
        assertFalse(button.suppress(false));
        assertTrue(button.press(true));
    }

    @Test
    void pressingOutsideTheToolDoesNotClaimGameplayInput() {
        var button = new OwnedPress();
        assertFalse(button.press(false));
        assertFalse(button.suppress(false));
        assertTrue(button.suppress(true));
    }
}
