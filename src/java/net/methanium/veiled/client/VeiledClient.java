package net.methanium.veiled.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.methanium.veiled.client.discord.VeiledDiscordPresence;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.hud.PauseMenuTweaks;
import net.methanium.veiled.client.hud.VeiledHud;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.animation.VeiledHandAnimations;
import net.methanium.veiled.voice.ClientVoiceGainState;

public final class VeiledClient
        implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        VeiledDiscordPresence.initialize();
        ClientTickEvents.END_CLIENT_TICK.register(VeiledDiscordPresence::onClientTick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> VeiledDiscordPresence.close());
        VeiledClientNetworking.register();
        VeiledMenuScreens.register();
        ClientMatchLoading.register();
        net.methanium.veiled.client.navigation.NavigationGraphReceiver.register();
        ClientCartographyNetworking.register();
        VeiledKeyMappings.register();
        VeiledScreenHooks.register();
        VeiledTitleMenu.register();
        VeiledMenuInput.register();
        PauseMenuTweaks.init();
        VeiledHud.register();
        net.methanium.veiled.client.hud.VeiledScreenNotifications.register();
        PositionMarkerParticles.register();
        NavigationPathRenderer.register();
        MapEditorGeometryRenderer.register();
        MapEditorHud.register();
        MapEditorTools.register();
        MapEditorLabelRenderer.register();
        ClientTickEvents.END_CLIENT_TICK.register(ClientUiState::tick);
        ClientTickEvents.END_CLIENT_TICK.register(ClientVeiledInventory::tick);
        ClientTickEvents.END_CLIENT_TICK.register(SpyglassZoomState::tick);
        VeiledHandAnimations.register();
        PointingNomination.register();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            VeiledDiscordPresence.onDisconnect();
            ClientLobbySetupAccessState.clear();
            ClientInventoryPolicyState.clear();
            ClientVeiledInventory.clear();
            ClientUiState.clear(client);
            ClientGameState.clear();
            ClientShopState.clear();
            ClientAudienceState.clear();
            ClientVictoryOpening.clear();
            SpyglassZoomState.reset();
            net.methanium.veiled.client.screen.ClientLetterPresentationStore.get().clear();
            ClientRosterSetupState.clear();
            ClientBookReferenceState.clear();
            ClientGameSettingsState.clear();
            net.methanium.veiled.client.locator.ClientLocatorBarState.clear();
            ClientMatchSetupState.clear();
            ClientMapEditorState.clear();
            ClientHandState.clear();
            ClientVoiceGainState.clear();
            VeiledHandAnimations.clear();
            PointingNomination.clear();
            net.methanium.veiled.debug.MemoryDiagnostics.logJvm("client-disconnect");
        });
    }
}
