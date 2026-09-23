package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

public final class VeiledScreenHooks {
    private VeiledScreenHooks() {}

    public static void register() {
        ScreenEvents.BEFORE_INIT.register(
            (
                client,
                screen,
                width,
                height
            ) -> {
                if (!ClientGameState
                        .inGame()) {
                    return;
                }

                if (!(screen
                        instanceof InventoryScreen)) {
                    return;
                }

                var player = client.player;
                if (player == null) {
                    return;
                }

                client.execute(() -> {
                    if (client.gui.screen()
                            == screen) {

                        client.gui.setScreen(
                            new VeiledScreen(player)
                        );
                    }
                });
            }
        );
    }
}
