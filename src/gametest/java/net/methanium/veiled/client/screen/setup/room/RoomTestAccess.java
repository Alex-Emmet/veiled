package net.methanium.veiled.client.screen.setup.room;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.screens.Screen;

public final class RoomTestAccess {
    private RoomTestAccess() {}
    public record Layout(UiRect header, UiRect navigation, UiRect utilities, UiRect body, UiRect status, UiRect actions, UiRect voice) {}
    public static Layout measure(int width, int height) { return measure(width, height, false); }
    public static Layout measure(int width, int height, boolean hostControls) {
        var layout = RoomLayout.measure(width, height, hostControls);
        return new Layout(layout.header(), layout.navigation(), layout.utilities(), layout.body(), layout.status(), layout.actions(), layout.voice());
    }
    public static UiRect body(PrivateRoomScreen screen) { return screen.layout().body(); }
    public static void selectSection(PrivateRoomScreen screen, String key) {
        var name = net.minecraft.network.chat.Component.translatable(key);
        var selector = net.minecraft.network.chat.Component.translatable("screen.veiled.room.section", name).getString();
        for (int attempt = 0; attempt < RoomRoute.Section.values().length; attempt++) {
            var buttons = screen.children().stream().filter(child -> child instanceof net.minecraft.client.gui.components.Button)
                .map(net.minecraft.client.gui.components.Button.class::cast).toList();
            var rail = buttons.stream().filter(button -> button.getMessage().getString().equals(name.getString())).findFirst();
            if (rail.isPresent()) {
                if (rail.orElseThrow().active) click(screen, rail.orElseThrow());
                return;
            }
            var cycle = buttons.stream().filter(button ->
                button.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                    && text.getKey().equals("screen.veiled.room.section")).findFirst().orElseThrow();
            if (cycle.getMessage().getString().equals(selector)) return;
            click(screen, cycle);
        }
        throw new AssertionError("Room section was unreachable: " + key);
    }

    private static void click(PrivateRoomScreen screen, AbstractWidget widget) {
        var event = new net.minecraft.client.input.MouseButtonEvent(widget.getX() + widget.getWidth() / 2.0,
            widget.getY() + widget.getHeight() / 2.0, new net.minecraft.client.input.MouseButtonInfo(
                com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0));
        if (!screen.mouseClicked(event, false)) throw new AssertionError("Room section control did not accept the click");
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
