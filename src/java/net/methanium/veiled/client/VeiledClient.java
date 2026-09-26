package net.methanium.veiled.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.hud.PauseMenuTweaks;
import net.methanium.veiled.client.hud.VeiledHud;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.animation.VeiledHandAnimations;

public final class VeiledClient
        implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        VeiledClientNetworking.register();
        VeiledKeyMappings.register();
        VeiledScreenHooks.register();
        PauseMenuTweaks.init();
        VeiledHud.register();
        PositionMarkerParticles.register();
        MapEditorMarkerParticles.register();
        MapEditorLabelRenderer.register();
        ClientTickEvents.END_CLIENT_TICK.register(ClientUiState::tick);
        VeiledHandAnimations.register();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ClientUiState.clear(client);
            ClientGameState.clear();
            ClientRoleSetupState.clear();
            ClientGameSettingsState.clear();
            ClientMapEditorState.clear();
            ClientHandState.clear();
            VeiledHandAnimations.clear();
        });
    }
}
