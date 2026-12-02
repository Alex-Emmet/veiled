package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

public final class ClientInventoryPolicyState {
    private static boolean restricted;

    private ClientInventoryPolicyState() {}

    public static boolean restricted() { return restricted; }
    public static void update(boolean value) { restricted = value; }
    public static void clear() { restricted = false; }
}
