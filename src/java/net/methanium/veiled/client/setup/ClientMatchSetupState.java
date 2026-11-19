package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.view.setup.room.MatchSetupView;

public final class ClientMatchSetupState {
    private static MatchSetupView view;
    private ClientMatchSetupState() {}
    public static MatchSetupView view() { return view; }
    public static boolean update(MatchSetupView incoming) {
        if (view != null && incoming.revision() < view.revision()) return false;
        if (incoming.equals(view)) return false;
        view = incoming;
        return true;
    }
    public static void clear() { view = null; }
}
