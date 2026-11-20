package net.methanium.veiled.client.session;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.navigation.*;

import net.methanium.veiled.client.*;

import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.history.ClientMatchHistory;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.recap.GameResultView;

public final class ClientGameState {
    private static PlayerGameView view;
    private static GameResultView lastResult;
    private static java.util.UUID lastResultMatchId;
    private static final net.methanium.veiled.network.projection.gameplay.MatchSnapshots snapshots = new net.methanium.veiled.network.projection.gameplay.MatchSnapshots();

    public static boolean receive(net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView snapshot) {
        if (ClientUiState.matchEnded(snapshot.matchId())) return false;
        return accept(snapshots.receive(snapshot));
    }

    public static boolean receive(net.methanium.veiled.network.view.gameplay.publicview.MatchClockView clock) {
        return !ClientUiState.matchEnded(clock.matchId()) && accept(snapshots.receive(clock));
    }

    public static boolean receive(net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView snapshot, java.util.UUID viewerId) {
        return !ClientUiState.matchEnded(snapshot.matchId()) && accept(snapshots.receive(snapshot, viewerId));
    }

    private static boolean accept(PlayerGameView combined) {
        if (combined == null) return false;
        var history = snapshots.historyHeads();
        if (history[0] != null) ClientMatchHistory.announce(combined.matchId(), false, history);
        update(ClientMatchHistory.attach(combined));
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

    public static void historyUpdated(PlayerGameView initial) {
        if (view == null) return;
        var previous = view;
        view = ClientMatchHistory.attach(view);
        boolean lettersChanged = initial != null
            && net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.acceptHistory(initial);
        lettersChanged |= net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.acceptHistory(view);
        ClientUiRefresh.request(net.minecraft.client.Minecraft.getInstance(), ClientPresentation.changes(previous, view, lettersChanged));
    }

    public static void clear() {
        net.methanium.veiled.client.recap.ending.ClientMatchEndState.clear();
        net.methanium.veiled.client.screen.diagram.ClientDiagramModels.clear();
        net.methanium.veiled.client.screen.book.workspace.ClientLetterInbox.clear();
        net.methanium.veiled.client.item.VeiledItemInputController.reset();
        ClientCartographyState.clear();
        snapshots.clear();
        ClientMatchHistory.clear();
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
        ClientMatchHistory.clear();
        view = null;
        if (ClientSpatialState.context() == null) NavigationPathRenderer.clear();
    }
    public static GameResultView lastResult() { return lastResult; }
    public static java.util.UUID lastResultMatchId() { return lastResultMatchId; }
    public static void clearResult() { lastResult = null; lastResultMatchId = null; }
}
