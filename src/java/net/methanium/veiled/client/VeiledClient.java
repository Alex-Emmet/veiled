package net.methanium.veiled.client;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.hud.*;
import net.methanium.veiled.client.navigation.*;
import net.methanium.veiled.client.photography.*;
import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.methanium.veiled.client.discord.VeiledDiscordPresence;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.hud.PauseMenuTweaks;
import net.methanium.veiled.client.hud.VeiledHud;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.methanium.veiled.client.animation.VeiledHandAnimations;
import net.methanium.veiled.infrastructure.voice.ClientVoiceGainState;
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
        net.methanium.veiled.client.atmosphere.ClientShaderAtmosphere.register();
        net.methanium.veiled.client.atmosphere.scene.ClientActorMembership.register();
        net.methanium.veiled.client.atmosphere.RendererPreferencesStore.register();
        net.minecraft.client.renderer.entity.EntityRenderers.register(
            net.methanium.veiled.block.VeiledBlocks.MOUNTED_DEVICE,
            net.methanium.veiled.client.item.MountedDeviceRenderer::new);
        net.methanium.veiled.client.network.ClientReleaseCompatibility.register();
        net.methanium.veiled.client.recap.ClientMatchRecapStore.settings();
        net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.spatial.SpatialProtocolPayload.TYPE, (payload, context) -> {});
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.spatial.SpatialContextPayload.TYPE,
            (payload, context) -> ClientSpatialState.receive(payload.update()));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.spatial.GuidancePayload.TYPE,
            (payload, context) -> ClientSpatialState.receive(payload.update()));
        net.methanium.veiled.client.boundary.ClientBoundaryNetworking.register();
        CapturePurpose.register();
        net.methanium.veiled.client.boundary.BoundaryRenderer.register();
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.spatial.LobbyDestinationsPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                net.methanium.veiled.client.session.ClientLobbyDestinationState.receive(payload)));
        net.methanium.veiled.client.network.ClientPayloadDispatch.register(
            net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload.TYPE,
            (payload, context) -> context.client().execute(() ->
                net.methanium.veiled.client.session.ClientLobbyTutorialState.receive(payload)));
        ClientPortalInteraction.register();
        net.methanium.veiled.client.observer.ClientChatAudience.register();
        CameraViewfinderState.register();
        net.methanium.veiled.client.item.GroundItemTargeting.register();
        net.methanium.veiled.client.item.GroundItemPromptRenderer.register();
        net.methanium.veiled.client.item.VeiledItemInputController.register();
        VeiledMenuScreens.register();
        ClientMatchLoading.register();
        net.methanium.veiled.client.navigation.ClientNavigationService.register();
        ClientCartographyNetworking.register();
        VeiledKeyMappings.register();
        net.methanium.veiled.client.onboarding.ClientOnboarding.register();
        VeiledScreenHooks.register();
        VeiledTitleMenu.register();
        VeiledMenuInput.register();
        net.methanium.veiled.client.screen.setup.room.RoomInputRouter.register();
        PauseMenuTweaks.init();
        VeiledHud.register();
        net.methanium.veiled.client.hud.VeiledScreenNotifications.register();
        NavigationSurfaceRenderer.register();
        MapEditorGeometryRenderer.register();
        MapEditorHud.register();
        MapEditorTools.register();
        MapEditorLabelRenderer.register();
        ClientTickEvents.END_CLIENT_TICK.register(ClientUiState::tick);
        ClientTickEvents.END_CLIENT_TICK.register(client -> net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.tick());
        ClientTickEvents.END_CLIENT_TICK.register(net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox::flushNotifications);
        ClientTickEvents.END_CLIENT_TICK.register(client -> net.methanium.veiled.client.panorama.ClientPanoramas.tick());
        ClientTickEvents.END_CLIENT_TICK.register(client -> net.methanium.veiled.client.screen.setup.room.RoomNavigation.reconcile(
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
                        net.methanium.veiled.client.screen.diagram.PlayerDiagramRenderer.resourcesChanged();
                        net.methanium.veiled.client.recap.ClientMatchRecapStore.resourcesChanged();
                        net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.referencesChanged();
                        ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(), java.util.Set.of(UiDomain.REFERENCE));
                    });
                }
            });
        ClientTickEvents.END_CLIENT_TICK.register(ClientVeiledInventory::tick);
        ClientTickEvents.END_CLIENT_TICK.register(net.methanium.veiled.client.observer.ClientObserverInventory::tick);
        ClientTickEvents.END_CLIENT_TICK.register(ClientSetupRecovery::tick);
        ClientTickEvents.END_CLIENT_TICK.register(net.methanium.veiled.client.network.ClientGameplayOutbox::tick);
        ClientTickEvents.END_CLIENT_TICK.register(client -> net.methanium.veiled.client.hosting.ClientCatalogueWorkflows.tick());
        ClientTickEvents.END_CLIENT_TICK.register(ClientShopState::tick);
        ClientTickEvents.END_CLIENT_TICK.register(net.methanium.veiled.client.network.ClientParticipantRequests::tick);
        ClientTickEvents.END_CLIENT_TICK.register(net.methanium.veiled.client.diagnostics.ClientUiOpening::tick);
        ClientTickEvents.END_CLIENT_TICK.register(SpyglassZoomState::tick);
        VeiledHandAnimations.register();
        PointingNomination.register();
        net.methanium.veiled.client.diagnostics.ClientDiagnostics.registerTickEnd();
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> net.methanium.veiled.client.diagnostics.ClientTelemetryShutdown.stop());
    }

}
