package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;
import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.hud.*;
import net.methanium.veiled.client.navigation.*;
import net.methanium.veiled.client.photography.*;
import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.discord.VeiledDiscordPresence;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.animation.VeiledHandAnimations;
import net.methanium.veiled.infrastructure.voice.ClientVoiceGainState;
import net.methanium.veiled.client.voice.VeiledSpatialVoice;

public final class ClientFeatureLifecycles {
    private ClientFeatureLifecycles() {}

    public static void matchEnding(java.util.UUID matchId) {
        if (!ownsMatch(matchId)) return;
        net.methanium.veiled.client.onboarding.ClientOnboarding.matchEnded(matchId);
        net.methanium.veiled.client.voice.ClientVoiceMixState.begin();
    }

    public static void returningToLobby(java.util.UUID matchId) {
        if (!ownsMatch(matchId)) return;
        net.methanium.veiled.client.recap.ending.ClientMatchEndState.clear();
        VeiledSpatialVoice.reset();
    }

    private static boolean ownsMatch(java.util.UUID matchId) {
        var participant = ClientGameState.view();
        var observer = ClientAudienceState.view();
        return participant != null && participant.matchId().equals(matchId)
            || observer != null && observer.match().matchId().equals(matchId);
    }

    public static void connectionClosed(net.minecraft.client.Minecraft client) {
        net.methanium.veiled.client.notebook.ClientNotebookSession.clear();
        net.methanium.veiled.client.onboarding.ClientOnboarding.clear();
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
        net.methanium.veiled.client.observer.ClientObserverInventory.clear();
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
        net.methanium.veiled.client.screen.book.workspace.ClientLetterPresentationStore.get().clear();
        ClientRosterSetupState.clear();
        ClientBookReferenceState.clear();
        ClientRoomState.clear();
        ClientCartographyCatalogueState.clear();
        net.methanium.veiled.client.screen.setup.room.RoomNavigation.clear();
        ClientGameSettingsState.clear();
        net.methanium.veiled.client.locator.ClientLocatorBarState.clear();
        ClientMatchSetupState.clear();
        ClientSetupSnapshotState.clear();
        ClientSetupRecovery.clear();
        net.methanium.veiled.client.hosting.ClientCatalogueWorkflows.clearRooms();
        ClientSetupOperations.clear();
        net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.clear();
        ClientMapEditorState.clear();
        ClientHandState.clear();
        ClientVoiceGainState.clear();
        VeiledSpatialVoice.reset();
        VeiledHandAnimations.clear();
        PointingNomination.clear();
        net.methanium.veiled.debug.MemoryDiagnostics.logJvm("client-disconnect");
    }
}
