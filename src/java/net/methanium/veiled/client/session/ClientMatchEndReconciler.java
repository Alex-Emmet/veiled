package net.methanium.veiled.client.session;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.photography.*;

import net.methanium.veiled.client.*;

import java.util.UUID;

import net.minecraft.client.Minecraft;

public final class ClientMatchEndReconciler {
    private ClientMatchEndReconciler() {}

    public static void end(UUID matchId, Minecraft client) {
        if (matchId == null || net.methanium.veiled.client.hud.ClientUiState.matchEnded(matchId)) return;

        var current = ClientGameState.view();
        if (current != null && !current.matchId().equals(matchId)) return;

        ClientUiRefresh.clear();
        net.methanium.veiled.client.hud.ClientUiState.matchEnded(matchId, client);
        ClientShopState.clear();
        if (client.gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen) {
            client.gui.setScreen(null);
        }
        net.methanium.veiled.client.photography.ClientCaptureOperations.clear();
        ClientPhotographCapture.clearPending();
        CameraViewfinderState.matchEnded(matchId);
        ClientAudienceState.ended(matchId);
        net.methanium.veiled.client.locator.ClientLocatorBarState.ended(matchId);
        ClientMatchLoading.clear(matchId);
        ClientCartographyState.ended(matchId);
        ClientPortalPolicyState.clear();
        ClientDoorKnocking.clearAvailability();

        if (current != null) ClientGameState.clearLiveSession();
        net.methanium.veiled.client.discord.VeiledDiscordPresence.onSessionEnded(matchId);

        net.methanium.veiled.client.recap.ClientMatchRecapStore.awaiting(matchId);
    }
}
