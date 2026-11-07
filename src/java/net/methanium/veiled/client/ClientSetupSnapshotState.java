package net.methanium.veiled.client;

import net.methanium.veiled.network.payload.setup.SetupSnapshotPayload;

public final class ClientSetupSnapshotState {
    private static SetupSnapshotPayload current;
    private ClientSetupSnapshotState() {}
    public static SetupSnapshotPayload current() { return current; }
    public static boolean update(SetupSnapshotPayload incoming) {
        if (current != null && incoming.revision() <= current.revision()) return false;
        current = incoming;
        return true;
    }
    public static void clear() { current = null; }
}
