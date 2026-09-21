package net.methanium.veiled.client;

import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.network.view.PlayerGameView;

public final class ClientGameState {
    private static PlayerGameView view;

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
        PlayerGameView previous = view;
        view = newView;
        ClientUiState.onViewChanged(previous, newView);
        ClientHandState.reconcile(newView.players());
    }

    public static void clear() {
        view = null;
    }
}
