package net.methanium.veiled.client;

import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.GameResultView;

public final class ClientGameState {
    private static PlayerGameView view;
    private static GameResultView lastResult;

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
        if (view == null && newView.result() == null) lastResult = null;
        PlayerGameView previous = view;
        view = newView;
        if (newView.result() != null) lastResult = newView.result();
        ClientUiState.onViewChanged(previous, newView);
        ClientHandState.reconcile(newView.players());
    }

    public static void clear() {
        view = null;
        lastResult = null;
    }

    public static void clearLiveSession() { view = null; }
    public static GameResultView lastResult() { return lastResult; }
    public static void clearResult() { lastResult = null; }
}
