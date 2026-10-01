package net.methanium.veiled.client;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.meeting.HandState;
import net.methanium.veiled.network.payload.ToggleHandPayload;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.methanium.veiled.client.screen.BookAndLetterScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;

public final class VeiledKeyMappings {
    private VeiledKeyMappings() {}

    private static final KeyMapping.Category
    CATEGORY =
        KeyMapping.Category.register(
            Veiled.id("gameplay")
        );

    private static final KeyMapping
    TOGGLE_HAND =
        KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.veiled.toggle_hand",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_H,
                CATEGORY
            )
        );

    private static final KeyMapping NOMINATE =
        KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.veiled.nominate",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_N,
                CATEGORY
            )
        );

    private static final KeyMapping OPEN_VEILED =
        KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.veiled.open",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_V,
                CATEGORY
            )
        );

    public static final KeyMapping OPEN_BOOK_AND_LETTER =
        KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.veiled.open_book_and_letter",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_R,
                CATEGORY
            )
        );

    public static boolean matchesBookAndLetter(KeyEvent event) {
        return OPEN_BOOK_AND_LETTER.matches(event);
    }

    public static void onScreenKeyPressed(Minecraft client, KeyEvent event) {
        if (TOGGLE_HAND.matches(event)) {
            toggleHand(client);
        }
        if (NOMINATE.matches(event)) {
            nominate(client);
        }
    }

    private static void toggleHand(Minecraft client) {
        if (client.player != null) {
            ClientPlayNetworking.send(new ToggleHandPayload());
        }
    }

    private static void nominate(Minecraft client) {
        if (client.player != null) {
            ClientPlayNetworking.send(new ToggleHandPayload(HandState.POINTING));
        }
    }

    public static void register() {
        ClientTickEvents
            .END_CLIENT_TICK
            .register(client -> {
                while (TOGGLE_HAND
                        .consumeClick()) {

                    toggleHand(client);
                }
                while (OPEN_VEILED.consumeClick()) {
                    if (client.player != null && ClientMapEditorState.view() != null) {
                        client.gui.setScreen(new net.methanium.veiled.client.screen.MapEditorScreen());
                    } else if (client.player != null && !client.player.isCreative()) {
                        client.gui.setScreen(new VeiledScreen(client.player));
                    }
                }
                while (OPEN_BOOK_AND_LETTER.consumeClick()) {
                    // Only open from gameplay so another GUI is never replaced.
                    if (client.player != null && client.gui.screen() == null) {
                        client.gui.setScreen(new BookAndLetterScreen());
                    }
                }
                while (NOMINATE.consumeClick()) {
                    nominate(client);
                }
            });
    }
}
