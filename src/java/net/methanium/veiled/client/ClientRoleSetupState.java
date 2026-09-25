package net.methanium.veiled.client;

import net.methanium.veiled.network.view.RoleSetupView;

public final class ClientRoleSetupState {
    private static RoleSetupView view;
    private ClientRoleSetupState() {}
    public static RoleSetupView view() { return view; }
    public static void update(RoleSetupView value) { view = value; }
    public static void clear() { view = null; }
}
