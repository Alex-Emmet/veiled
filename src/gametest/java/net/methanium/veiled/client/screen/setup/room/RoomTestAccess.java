package net.methanium.veiled.client.screen.setup.room;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

import net.minecraft.client.gui.screens.Screen;

public final class RoomTestAccess {
    private RoomTestAccess() {}
    public static BookLayout layout(int width, int height) { return BookLayout.measure(width, height); }
    public static void selectTab(Screen screen, String key) { click(screen, control(screen, key)); }
    public static AbstractWidget control(Screen screen, String key) {
        String label = net.minecraft.network.chat.Component.translatable(key).getString();
        return screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
            .filter(widget -> widget.getMessage().getString().equals(label)).findFirst()
            .orElseThrow(() -> new AssertionError("Room control was unreachable: " + key));
    }
    /** The clickable value of a rule on the visible page. */
    public static AbstractWidget value(Screen screen, String setting) {
        String name = net.methanium.veiled.client.screen.setup.settings.RuleValueText.name(setting).getString() + ": ";
        return screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
            .filter(widget -> widget.getMessage().getString().startsWith(name)).reduce((first, second) -> second)
            .orElseThrow(() -> new AssertionError("Rule is not on this page: " + setting));
    }
    public static boolean has(Screen screen, String key) {
        String label = net.minecraft.network.chat.Component.translatable(key).getString();
        return screen.children().stream().anyMatch(child -> child instanceof AbstractWidget widget && widget.getMessage().getString().equals(label));
    }

    public static void click(Screen screen, AbstractWidget widget) {
        var event = new net.minecraft.client.input.MouseButtonEvent(widget.getX() + widget.getWidth() / 2.0,
            widget.getY() + widget.getHeight() / 2.0, new net.minecraft.client.input.MouseButtonInfo(
                com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0));
        if (!screen.mouseClicked(event, false)) throw new AssertionError("Room control did not accept the click: " + widget.getMessage().getString());
        screen.mouseReleased(event);
    }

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
