package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.view.setup.roster.RosterSetupView;

public final class ClientRosterSetupState {
    private static RosterSetupView view;
    private ClientRosterSetupState() {}
    public static RosterSetupView view() { return view; }
    public static boolean update(RosterSetupView incoming) {
        if (view != null && incoming.revision() < view.revision()) return false;
        if (incoming.equals(view)) return false;
        view = incoming;
        return true;
    }
    public static java.util.Optional<net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView> entry(String roleId) {
        if (view == null) return java.util.Optional.empty();
        return view.roles().stream().filter(entry -> entry.role().id().equals(roleId)).findFirst();
    }
    public static void clear() { view = null; }
}
