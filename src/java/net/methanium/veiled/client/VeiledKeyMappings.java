package net.methanium.veiled.client;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.Veiled;
<<<<<<< HEAD
import net.methanium.veiled.client.hotbar.HotbarAction;
import net.methanium.veiled.network.payload.ReadyPayload;
=======
import net.methanium.veiled.network.payload.ToggleHandPayload;
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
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

<<<<<<< HEAD
                    VeiledInteractionLauncher.activate(new HotbarAction.ToggleHand());
                }
                while (READY.consumeClick()) {
                    if (ClientGameState.inGame()) ClientPlayNetworking.send(new ReadyPayload());
=======
                    if (ClientGameState.inGame()) ClientPlayNetworking.send(
                        new ToggleHandPayload(ClientGameState.view().matchId()));
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
                }
                while (OPEN_VEILED.consumeClick()) {
                    if (client.player != null && !client.player.isCreative()) {
                        client.gui.setScreen(new VeiledScreen(client.player));
                    }
                }
            });
    }
}
