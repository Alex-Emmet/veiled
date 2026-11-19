package net.methanium.veiled.client;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.methanium.veiled.client.screen.inventory.VeiledScreen;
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
                if (net.methanium.veiled.client.screen.setup.room.RoomNavigation.required()) return;
                if (!(screen instanceof InventoryScreen) && !(screen instanceof CreativeModeInventoryScreen)) {
                    return;
                }

                var player = client.player;
                if (player == null) {
                    return;
                }

                if (screen instanceof CreativeModeInventoryScreen || ClientMapEditorState.view() != null) return;

                Screen replacement;
                if (ClientAudienceState.isLocalOrdinaryObserver()) {
                    client.execute(() -> {
                        if (client.gui.screen() == screen)
                            net.methanium.veiled.client.observer.ClientObserverInventory.request(client);
                    });
                    return;
                } else if (ClientLobbySetupAccessState.canOpen() && !ClientGameState.inGame()) {
                    replacement = new net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen();
                } else if (ClientInventoryPolicyState.restricted()) {
                    client.execute(() -> {
                        if (client.gui.screen() == screen) ClientVeiledInventory.request(client);
                    });
                    return;
                } else {
                    return;
                }

                client.execute(() -> {
                    if (client.gui.screen()
                            == screen) {

                        client.gui.setScreen(replacement);
                    }
                });
            }
        );
    }
}
