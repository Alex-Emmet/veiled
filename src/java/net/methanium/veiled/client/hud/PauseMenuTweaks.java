package net.methanium.veiled.client.hud;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.Set;

public final class PauseMenuTweaks {

    private static final Set<String> REMOVED_BUTTONS = Set.of(
            "gui.stats",
            "gui.advancements"
    );

    private PauseMenuTweaks() {}

    public static void init() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof PauseScreen)) {
                return;
            }

            Screens.getWidgets(screen).removeIf(button -> {
                if (!(button.getMessage().getContents()
                        instanceof TranslatableContents contents)) {
                    return false;
                }

                return REMOVED_BUTTONS.contains(contents.getKey());
            });

            if (ClientGameState.inGame()) {
                Screens.getWidgets(screen).add(
                    Button.builder(Component.translatable("screen.veiled.main"),
                        ignored -> {
                            if (client.player != null) {
                                client.gui.setScreen(new VeiledScreen(client.player));
                            }
                        })
                        .bounds(width / 2 - 102, height / 4 + 144, 204, 20)
                        .build()
                );
            }
        });
    }
}
