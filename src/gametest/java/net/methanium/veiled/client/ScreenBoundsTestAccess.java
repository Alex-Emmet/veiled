package net.methanium.veiled.client;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;

public final class ScreenBoundsTestAccess {
    private ScreenBoundsTestAccess() {}
    public static void assertBounds(Screen screen, String message) {
        for (var child : screen.children()) if (child instanceof AbstractWidget widget && widget.visible
                && (widget.getX() < 0 || widget.getY() < 0 || widget.getX() + widget.getWidth() > screen.width
                    || widget.getY() + widget.getHeight() > screen.height)) throw new AssertionError(message);
    }
}
