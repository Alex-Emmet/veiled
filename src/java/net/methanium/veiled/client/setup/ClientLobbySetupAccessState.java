package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.*;

public final class ClientLobbySetupAccessState {
    private static boolean allowed;
    private ClientLobbySetupAccessState() {}
    public static boolean canOpen() { return allowed; }
    public static void update(boolean value) { allowed = value; }
    public static void clear() { allowed = false; }
}
