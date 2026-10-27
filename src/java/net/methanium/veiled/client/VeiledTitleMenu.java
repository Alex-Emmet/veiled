package net.methanium.veiled.client;

import java.util.Set;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FriendsButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

public final class VeiledTitleMenu {
    private static final Set<String> REMOVED_BUTTONS = Set.of(
        "menu.singleplayer", "menu.multiplayer", "menu.online",
        "menu.playdemo", "menu.resetdemo", "options.accessibility"
    );

    private VeiledTitleMenu() {}

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof TitleScreen)) return;

            var widgets = Screens.getWidgets(screen);
            int joinY = height / 4 + 48;
            widgets.removeIf(widget -> widget instanceof FriendsButton || REMOVED_BUTTONS.contains(key(widget)));
            for (var widget : widgets) {
                switch (key(widget)) {
                    case "menu.options" -> widget.setPosition(width / 2 - 100, joinY + 24);
                    case "menu.quit" -> widget.setPosition(width / 2 + 2, joinY + 24);
                    case "options.language" -> widget.setPosition(width / 2 - 124, joinY + 24);
                }
            }

            Button join = Button.builder(Component.translatable("menu.veiled.join"),
                button -> {
                    if (client.hasControlDown() && client.hasShiftDown()) {
                        client.gui.setScreen(new JoinMultiplayerScreen(screen));
                    } else {
                        VeiledServerConnection.join(screen);
                    }
                })
                .bounds(width / 2 - 100, joinY, 200, 20).build();
            join.active = client.allowsMultiplayer();
            if (!join.active) {
                join.setTooltip(Tooltip.create(Component.translatable("menu.veiled.multiplayer_unavailable")));
            }
            widgets.addFirst(join);
        });
    }

    private static String key(AbstractWidget widget) {
        return widget.getMessage().getContents() instanceof TranslatableContents contents ? contents.getKey() : "";
    }
}
