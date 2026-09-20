package net.methanium.veiled.client;

import net.fabricmc.api.ClientModInitializer;
import net.methanium.veiled.client.hud.PauseMenuTweaks;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

public final class VeiledClient
        implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        VeiledClientNetworking.register();
        VeiledKeyMappings.register();
        VeiledScreenHooks.register();
        PauseMenuTweaks.init();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientGameState.clear());
    }
}
