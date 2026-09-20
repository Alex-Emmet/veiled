package net.methanium.veiled.client;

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
        view = newView;
    }

    public static void clear() {
        view = null;
    }
}
