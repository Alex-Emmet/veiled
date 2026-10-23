package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.methanium.veiled.client.screen.VeiledScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;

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
                if (!(screen instanceof InventoryScreen) && !(screen instanceof CreativeModeInventoryScreen)) {
                    return;
                }

                var player = client.player;
                if (player == null) {
                    return;
                }

                if (screen instanceof CreativeModeInventoryScreen || ClientMapEditorState.view() != null) return;

                Screen replacement;
                if (ClientAudienceState.observing()) {
                    replacement = new net.methanium.veiled.client.screen.ObserverScreen();
                } else if (ClientLobbySetupAccessState.canOpen() && !ClientGameState.inGame()) {
                    replacement = new net.methanium.veiled.client.screen.MatchSetupScreen();
                } else if (ClientInventoryPolicyState.restricted()) {
                    replacement = new VeiledScreen(player);
                } else {
                    return;
                }

                client.execute(() -> {
                    if (client.gui.screen()
                            == screen) {

                        client.gui.setScreen(
                            replacement
                        );
                    }
                });
            }
        );
    }
}
