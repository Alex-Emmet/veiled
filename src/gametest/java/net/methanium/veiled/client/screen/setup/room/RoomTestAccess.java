package net.methanium.veiled.client.screen.setup.room;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

import net.methanium.veiled.client.screen.ReferencePanel;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.screens.Screen;

public final class RoomTestAccess {
    private RoomTestAccess() {}
    public record Layout(UiRect header, UiRect navigation, UiRect body, UiRect status, UiRect actions, UiRect voice) {}
    public static Layout measure(int width, int height) { return measure(width, height, false); }
    public static Layout measure(int width, int height, boolean hostControls) {
        var layout = RoomLayout.measure(width, height, hostControls);
        return new Layout(layout.header(), layout.navigation(), layout.body(), layout.status(), layout.actions(), layout.voice());
    }
    public static ReferencePanel viewport(UiRect bounds, ReferencePanel panel) { return new RoomPanelViewport(bounds, panel); }
    public static boolean joining(Screen screen) { return screen instanceof RoomJoiningScreen; }
    public static void checkBack(Minecraft client, Screen screen, Screen back, int width, int height) {
        client.gui.setScreen(screen); screen.resize(width, height); assertBounds(screen);
        screen.keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_E, 0, 0));
        if (client.gui.screen() != back) throw new AssertionError("Inventory did not go Back from " + screen.getClass());
        client.gui.setScreen(screen); screen.resize(width, height); screen.keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0));
        if (client.gui.screen() != back) throw new AssertionError("Escape did not go Back from " + screen.getClass());
    }
    public static void assertBounds(Screen screen) {
        if (screen.isPauseScreen()) throw new AssertionError("Setup must not pause server-side configuration updates");
        for (var child : screen.children()) if (child instanceof AbstractWidget widget && widget.visible) {
            if (widget.getX() < 0 || widget.getY() < 0 || widget.getX() + widget.getWidth() > screen.width
                    || widget.getY() + widget.getHeight() > screen.height)
                throw new AssertionError("Widget outside " + screen.width + "x" + screen.height + " in " + screen.getClass());
        }
    }

}
