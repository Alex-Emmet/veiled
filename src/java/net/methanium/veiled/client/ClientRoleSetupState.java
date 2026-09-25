package net.methanium.veiled.client;

import net.methanium.veiled.network.view.RoleSetupView;

public final class ClientRoleSetupState {
    private static RoleSetupView view;
    private ClientRoleSetupState() {}
    public static RoleSetupView view() { return view; }
    public static boolean update(RoleSetupView incoming) {
        if (view != null && incoming.revision() < view.revision()) return false;
        view = incoming;
        return true;
    }
    public static java.util.Optional<net.methanium.veiled.network.view.RoleSetupEntryView> entry(String roleId) {
        if (view == null) return java.util.Optional.empty();
        return view.roles().stream().filter(entry -> entry.role().id().equals(roleId)).findFirst();
    }
    public static void clear() { view = null; }
}
