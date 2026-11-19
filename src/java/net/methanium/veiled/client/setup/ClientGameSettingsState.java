package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.view.setup.settings.GameSettingsView;

public final class ClientGameSettingsState {
    private static GameSettingsView view;
    private ClientGameSettingsState() {}
    public static boolean update(GameSettingsView next) {
        if (view != null && next.revision() < view.revision()) return false;
        if (next.equals(view)) return false;
        view = next; return true;
    }
    public static GameSettingsView view() { return view; }
    public static void clear() { view = null; }
}
