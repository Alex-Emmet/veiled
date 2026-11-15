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
        net.methanium.veiled.client.recap.ClientMatchRecapStore.settings();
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
        net.methanium.veiled.client.screen.RoomInputRouter.register();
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
        ClientTickEvents.END_CLIENT_TICK.register(net.methanium.veiled.client.screen.ClientLetterInbox::flushNotifications);
        ClientTickEvents.END_CLIENT_TICK.register(client -> net.methanium.veiled.client.panorama.ClientPanoramas.tick());
        ClientTickEvents.END_CLIENT_TICK.register(client -> net.methanium.veiled.client.screen.RoomNavigation.reconcile(
            net.methanium.veiled.debug.client.NavigationReason.RECONCILE));
        ClientPlayConnectionEvents.INIT.register((handler, client) -> net.methanium.veiled.client.hosting.PrivateHosting.bind(handler.getConnection()));
        net.methanium.veiled.client.panorama.RoomBorderMarkers.register();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> net.methanium.veiled.client.panorama.ClientPanoramas.shutdown());
        net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES).registerReloadListener(
            new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
                @Override public net.minecraft.resources.Identifier getFabricId(){return net.methanium.veiled.Veiled.id("panorama_cache");}
                @Override public void onResourceManagerReload(net.minecraft.server.packs.resources.ResourceManager resources){net.minecraft.client.Minecraft.getInstance().execute(net.methanium.veiled.client.panorama.ClientPanoramas::reload);}
            });
        net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES).registerReloadListener(
            new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
                @Override public net.minecraft.resources.Identifier getFabricId() { return net.methanium.veiled.Veiled.id("recap_layout"); }
                @Override public void onResourceManagerReload(net.minecraft.server.packs.resources.ResourceManager resources) {
                    net.minecraft.client.Minecraft.getInstance().execute(() -> {
                        net.methanium.veiled.client.recap.ClientMatchRecapStore.resourcesChanged();
                        net.methanium.veiled.client.screen.ClientLetterInbox.referencesChanged();
                        ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(), java.util.Set.of(UiDomain.REFERENCE));
                    });
                }
            });
        ClientTickEvents.END_CLIENT_TICK.register(ClientVeiledInventory::tick);
        ClientTickEvents.END_CLIENT_TICK.register(ClientSetupRecovery::tick);
        ClientTickEvents.END_CLIENT_TICK.register(ClientShopState::tick);
        ClientTickEvents.END_CLIENT_TICK.register(net.methanium.veiled.client.diagnostics.ClientUiOpening::tick);
        ClientTickEvents.END_CLIENT_TICK.register(SpyglassZoomState::tick);
        VeiledHandAnimations.register();
        PointingNomination.register();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (!ClientRoomSession.disconnected(handler.getConnection())) return;
            clearConnectionState(client);
        });
        net.methanium.veiled.client.diagnostics.ClientDiagnostics.registerTickEnd();
    }

    static void clearConnectionState(net.minecraft.client.Minecraft client) {
            net.methanium.veiled.client.diagnostics.ClientUiOpening.clear();
            ClientUiRefresh.clear();
            net.methanium.veiled.client.panorama.ClientPanoramas.disconnect();
            net.methanium.veiled.client.panorama.RoomBorderMarkers.clear();
            net.methanium.veiled.client.hosting.ClientHostedMapProgress.clear();
            net.methanium.veiled.client.hosting.ClientHostedMapSelection.clear();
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
            net.methanium.veiled.client.recap.ClientMatchRecapStore.clear();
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
            ClientSetupRecovery.clear();
            ClientSetupOperations.clear();
            net.methanium.veiled.client.screen.SetupDashboardModel.clear();
            ClientMapEditorState.clear();
            ClientHandState.clear();
            ClientVoiceGainState.clear();
            VeiledSpatialVoice.reset();
            VeiledHandAnimations.clear();
            PointingNomination.clear();
            net.methanium.veiled.debug.MemoryDiagnostics.logJvm("client-disconnect");
    }
}
