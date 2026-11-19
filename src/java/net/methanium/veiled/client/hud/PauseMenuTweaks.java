package net.methanium.veiled.client.hud;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.session.*;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.session.ClientVeiledInventory;
import net.methanium.veiled.client.session.ClientInventoryPolicyState;
import net.methanium.veiled.client.editor.ClientMapEditorState;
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

            var removed = Screens.getWidgets(screen).stream().filter(button -> {
                if (!(button.getMessage().getContents()
                        instanceof TranslatableContents contents)) {
                    return false;
                }

                return REMOVED_BUTTONS.contains(contents.getKey());
            }).toList();
            if (removed.isEmpty()) return;
            Screens.getWidgets(screen).removeAll(removed);
            int left = removed.stream().mapToInt(button -> button.getX()).min().orElseThrow();
            int right = removed.stream().mapToInt(button -> button.getX() + button.getWidth()).max().orElseThrow();
            int top = removed.getFirst().getY();

            if (client.player != null && ClientMapEditorState.view() != null) {
                Screens.getWidgets(screen).add(
                    Button.builder(Component.translatable("screen.veiled.map_editor.title"),
                        ignored -> client.gui.setScreen(ClientMapEditorState.panel()))
                        .bounds(left, top, right - left, 20).build());
            } else if (client.player != null && ClientInventoryPolicyState.restricted()) {
                Screens.getWidgets(screen).add(
                    Button.builder(Component.translatable("screen.veiled.main"),
                        ignored -> {
                            client.gui.setScreen(null);
                            ClientVeiledInventory.request(client);
                        })
                        .bounds(left, top, right - left, 20)
                        .build()
                );
            }
        });
    }
}
