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
import net.methanium.veiled.client.voice.VeiledSpatialVoice;

public final class VeiledClient
        implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        net.methanium.veiled.client.diagnostics.ClientDiagnostics.initialize();
        net.methanium.veiled.client.hosting.PrivateHosting.register();
        VeiledSpatialVoice.initialize();
        ClientTickEvents.END_CLIENT_TICK.register(VeiledSpatialVoice::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> VeiledSpatialVoice.shutdown());
        VeiledDiscordPresence.initialize();
        ClientTickEvents.END_CLIENT_TICK.register(VeiledDiscordPresence::onClientTick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> VeiledDiscordPresence.close());
        VeiledClientNetworking.register();
        net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.spatial.SpatialProtocolPayload.TYPE, (payload, context) -> {});
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.spatial.TutorialNoticePayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientTutorialState.receive(payload)));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.spatial.SpatialContextPayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientSpatialState.receive(payload.update())));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.spatial.GuidancePayload.TYPE,
            (payload, context) -> context.client().execute(() -> ClientSpatialState.receive(payload.update())));
        ClientPortalInteraction.register();
        CameraViewfinderState.register();
        net.methanium.veiled.client.item.GroundItemTargeting.register();
        net.methanium.veiled.client.item.GroundItemPromptRenderer.register();
        net.methanium.veiled.client.item.VeiledItemInputController.register();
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
        ClientTickEvents.END_CLIENT_TICK.register(client -> net.methanium.veiled.client.screen.SetupDashboardModel.tick());
        ClientTickEvents.END_CLIENT_TICK.register(ClientVeiledInventory::tick);
        ClientTickEvents.END_CLIENT_TICK.register(SpyglassZoomState::tick);
        VeiledHandAnimations.register();
        PointingNomination.register();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ClientSpatialState.disconnected();
            net.methanium.veiled.client.photography.ClientCaptureOperations.clear();
            ClientPhotographCapture.clearPending();
            VeiledDiscordPresence.onDisconnect();
            ClientLobbySetupAccessState.clear();
            ClientInventoryPolicyState.clear();
            ClientVeiledInventory.clear();
            ClientUiState.clear(client);
            ClientGameState.clear();
            ClientPortalPolicyState.clear();
            ClientMatchLifecycleState.clear();
            ClientShopState.clear();
            ClientAudienceState.clear();
            ClientVictoryOpening.clear();
            SpyglassZoomState.reset();
            CameraViewfinderState.clear();
            net.methanium.veiled.client.item.GroundItemTargeting.clear();
            net.methanium.veiled.client.item.VeiledItemInputController.reset();
            net.methanium.veiled.client.screen.ClientLetterPresentationStore.get().clear();
            ClientRosterSetupState.clear();
            ClientBookReferenceState.clear();
            ClientRoomState.clear();
            ClientCartographyCatalogueState.clear();
            net.methanium.veiled.client.screen.RoomNavigation.clear();
            ClientGameSettingsState.clear();
            net.methanium.veiled.client.locator.ClientLocatorBarState.clear();
            ClientMatchSetupState.clear();
            ClientSetupSnapshotState.clear();
            ClientSetupOperations.clear();
            net.methanium.veiled.client.screen.SetupDashboardModel.clear();
            ClientMapEditorState.clear();
            ClientHandState.clear();
            ClientVoiceGainState.clear();
            VeiledSpatialVoice.reset();
            VeiledHandAnimations.clear();
            PointingNomination.clear();
            net.methanium.veiled.debug.MemoryDiagnostics.logJvm("client-disconnect");
        });
        net.methanium.veiled.client.diagnostics.ClientDiagnostics.registerTickEnd();
    }
}
