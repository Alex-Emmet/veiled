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
    private static ClientCleanupScope connection;

    private ClientFeatureLifecycles() {}

    static ClientCleanupScope newScope() {
        return new ClientCleanupScope(ClientRoomSession::checkThread, ClientFeatureLifecycles::report);
    }

    static void connectionOpened() {
        connection = newScope();
        connection.own("ClientSpatialState", ClientSpatialState::disconnected);
    }

    public static void matchEnding(java.util.UUID matchId) {
        if (!ownsMatch(matchId)) return;
        cleanup("ClientPhysicalDocumentSession", net.methanium.veiled.client.document.ClientPhysicalDocumentSession::clear);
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
        var previous = connection;
        connection = null;
        if (previous != null) previous.close();
        cleanup("ClientGameplayOutbox", net.methanium.veiled.client.network.ClientGameplayOutbox::clear);
        cleanup("ClientParticipantRequests", net.methanium.veiled.client.network.ClientParticipantRequests::clear);
        cleanup("ClientNotebookSession", net.methanium.veiled.client.notebook.ClientNotebookSession::clear);
        cleanup("ClientPhysicalDocumentSession", net.methanium.veiled.client.document.ClientPhysicalDocumentSession::clear);
        cleanup("ClientOnboarding", net.methanium.veiled.client.onboarding.ClientOnboarding::clear);
        cleanup("ClientUiOpening", net.methanium.veiled.client.diagnostics.ClientUiOpening::clear);
        cleanup("ClientUiRefresh", ClientUiRefresh::clear);
        cleanup("ClientPanoramas", net.methanium.veiled.client.panorama.ClientPanoramas::disconnect);
        cleanup("RoomBorderMarkers", net.methanium.veiled.client.panorama.RoomBorderMarkers::clear);
        cleanup("ClientHostedMapProgress", net.methanium.veiled.client.hosting.ClientHostedMapProgress::clear);
        cleanup("ClientHostedMapSelection", net.methanium.veiled.client.hosting.ClientHostedMapSelection.get()::clear);
        cleanup("ClientCaptureOperations", net.methanium.veiled.client.photography.ClientCaptureOperations::clear);
        cleanup("ClientPhotographCapture", ClientPhotographCapture::clearPending);
        cleanup("VeiledDiscordPresence", VeiledDiscordPresence::onDisconnect);
        cleanup("ClientLobbySetupAccessState", ClientLobbySetupAccessState::clear);
        cleanup("ClientInventoryPolicyState", ClientInventoryPolicyState::clear);
        cleanup("ClientVeiledInventory", ClientVeiledInventory::clear);
        cleanup("ClientObserverInventory", net.methanium.veiled.client.observer.ClientObserverInventory::clear);
        cleanup("ClientUiState", () -> ClientUiState.clear(client));
        cleanup("ClientGameState", ClientGameState::clear);
        cleanup("ClientPortalPolicyState", ClientPortalPolicyState::clear);
        cleanup("ClientMatchLifecycleState", ClientMatchLifecycleState::clear);
        cleanup("ClientShopState", ClientShopState::clear);
        cleanup("ClientAudienceState", ClientAudienceState::clear);
        cleanup("ClientMatchRecapStore", net.methanium.veiled.client.recap.ClientMatchRecapStore::clear);
        cleanup("SpyglassZoomState", SpyglassZoomState::reset);
        cleanup("CameraViewfinderState", CameraViewfinderState::clear);
        cleanup("GroundItemTargeting", net.methanium.veiled.client.item.GroundItemTargeting::clear);
        cleanup("VeiledItemInputController", net.methanium.veiled.client.item.VeiledItemInputController::reset);
        cleanup("ClientLetterPresentationStore", () -> net.methanium.veiled.client.screen.book.workspace.ClientLetterPresentationStore.get().clear());
        cleanup("ClientBookReferenceState", ClientBookReferenceState::clear);
        cleanup("ClientRoomState", ClientRoomState::clear);
        cleanup("ClientCartographyCatalogueState", ClientCartographyCatalogueState::clear);
        cleanup("RoomNavigation", net.methanium.veiled.client.screen.setup.room.RoomNavigation::clear);
        cleanup("ClientLocatorBarState", net.methanium.veiled.client.locator.ClientLocatorBarState::clear);
        cleanup("ClientSetupDelivery", ClientSetupDelivery::clear);
        cleanup("ClientSetupSnapshotState", ClientSetupSnapshotState::clear);
        cleanup("ClientSetupRecovery", ClientSetupRecovery::clear);
        cleanup("ClientCatalogueWorkflows", net.methanium.veiled.client.hosting.ClientCatalogueWorkflows::clearRooms);
        cleanup("ClientSetupOperations", ClientSetupOperations::clear);
        cleanup("SetupDashboardModel", net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel::clear);
        cleanup("ClientMapEditorState", ClientMapEditorState::clear);
        cleanup("ClientHandState", ClientHandState::clear);
        cleanup("ClientVoiceGainState", ClientVoiceGainState::clear);
        cleanup("VeiledSpatialVoice", VeiledSpatialVoice::reset);
        cleanup("VeiledHandAnimations", VeiledHandAnimations::clear);
        cleanup("PointingNomination", PointingNomination::clear);
        cleanup("MemoryDiagnostics", () -> net.methanium.veiled.debug.MemoryDiagnostics.logJvm("client-disconnect"));
    }

    private static void cleanup(String owner, Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException | LinkageError failure) {
            report(owner, failure);
        }
    }

    private static void report(String owner, Throwable failure) {
        net.methanium.veiled.Veiled.LOGGER.error("Client cleanup failed for {} ({})", owner,
            failure.getClass().getName());
    }
}
