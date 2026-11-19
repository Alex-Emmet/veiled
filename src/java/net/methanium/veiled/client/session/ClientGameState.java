package net.methanium.veiled.client.session;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.navigation.*;

import net.methanium.veiled.client.*;

import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.recap.GameResultView;

public final class ClientGameState {
    private static PlayerGameView view;
    private static GameResultView lastResult;
    private static java.util.UUID lastResultMatchId;
    private static final net.methanium.veiled.network.projection.gameplay.MatchSnapshots snapshots = new net.methanium.veiled.network.projection.gameplay.MatchSnapshots();

    public static boolean receive(net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView snapshot) {
        if (ClientUiState.matchEnded(snapshot.matchId())) return false;
        var combined = snapshots.receive(snapshot);
        if (combined == null) return false;
        update(combined);
        return true;
    }

    public static boolean receive(net.methanium.veiled.network.view.gameplay.publicview.MatchClockView clock) {
        if (ClientUiState.matchEnded(clock.matchId())) return false;
        var combined = snapshots.receive(clock);
        if (combined == null) return false;
        update(combined);
        return true;
    }

    public static boolean receive(net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView snapshot, java.util.UUID viewerId) {
        if (ClientUiState.matchEnded(snapshot.matchId())) return false;
        var combined = snapshots.receive(snapshot, viewerId);
        if (combined == null) return false;
        update(combined);
        return true;
    }

    private ClientGameState() {}

    public static boolean inGame() {
        return view != null;
    }

    public static PlayerGameView view() {
        return view;
    }

    public static void update(
        PlayerGameView newView
    ) {
        if (view == null && newView.result() == null) {
            lastResult = null;
            lastResultMatchId = null;
        }
        PlayerGameView previous = view;
        if (previous != null && (!previous.matchId().equals(newView.matchId()) || !previous.selfId().equals(newView.selfId()))) ClientShopState.clear();
        ClientCartographyState.reconcile(newView.matchId());
        view = newView;
        net.methanium.veiled.client.screen.diagram.ClientDiagramModels.accept(newView);
        boolean lettersChanged = net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.acceptGame(newView);
        ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(), ClientPresentation.changes(previous, newView, lettersChanged));
        if (newView.result() != null) {
            lastResult = newView.result();
            lastResultMatchId = newView.matchId();
        }
        ClientUiState.onViewChanged(previous, newView);
        NavigationPathRenderer.reconcile(newView);
        ClientHandState.reconcile(newView.players());
        net.methanium.veiled.client.onboarding.ClientOnboarding.participantViewAccepted(previous, newView);
    }

    public static void clear() {
        net.methanium.veiled.client.recap.ending.ClientMatchEndState.clear();
        net.methanium.veiled.client.screen.diagram.ClientDiagramModels.clear();
        net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.clear();
        net.methanium.veiled.client.item.VeiledItemInputController.reset();
        ClientCartographyState.clear();
        snapshots.clear();
        NavigationPathRenderer.clear();
        view = null;
        lastResult = null;
        lastResultMatchId = null;
    }

    public static void clearLiveSession() {
        net.methanium.veiled.client.notebook.ClientNotebookSession.clear();
        net.methanium.veiled.client.recap.ending.ClientMatchEndState.clear();
        if (view != null) net.methanium.veiled.client.onboarding.ClientOnboarding.matchEnded(view.matchId());
        net.methanium.veiled.client.screen.diagram.ClientDiagramModels.clear();
        net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.clear();
        ClientPortalPolicyState.clear();
        net.methanium.veiled.client.item.VeiledItemInputController.reset();
        if (view != null) ClientCartographyState.ended(view.matchId());
        if (view != null) snapshots.end(view.matchId());
        view = null;
        if (ClientSpatialState.context() == null) NavigationPathRenderer.clear();
    }
    public static GameResultView lastResult() { return lastResult; }
    public static java.util.UUID lastResultMatchId() { return lastResultMatchId; }
    public static void clearResult() { lastResult = null; lastResultMatchId = null; }
}
