package net.methanium.veiled.client;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.ToggleHandPayload;
import net.methanium.veiled.network.payload.ReadyPayload;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.minecraft.client.KeyMapping;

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

    private static final KeyMapping READY =
        KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.veiled.ready",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_R,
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

    public static void register() {
        ClientTickEvents
            .END_CLIENT_TICK
            .register(client -> {
                while (TOGGLE_HAND
                        .consumeClick()) {

                    ClientPlayNetworking.send(
                        new ToggleHandPayload()
                    );
                }
                while (READY.consumeClick()) {
                    if (ClientGameState.inGame()) ClientPlayNetworking.send(new ReadyPayload());
                }
                while (OPEN_VEILED.consumeClick()) {
                    if (client.player != null && !client.player.isCreative()) {
                        client.gui.setScreen(new VeiledScreen(client.player));
                    }
                }
            });
    }
}
