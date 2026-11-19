package net.methanium.veiled.client.setup;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;

public final class ClientSetupSnapshotState {
    private static SetupSnapshotPayload current;
    private ClientSetupSnapshotState() {}
    public static SetupSnapshotPayload current() { return current; }
    public static SetupSnapshotPayload available() {
        var room = ClientRoomState.view();
        return room != null && room.capabilities().editSetup() && current != null && room.roomEpoch().equals(current.roomEpoch()) ? current : null;
    }
    public static boolean revisionsCurrent() {
        var snapshot = available();
        var room = ClientRoomState.view();
        return snapshot != null && snapshot.configRevision() == room.configRevision()
            && snapshot.editorContextRevision() == room.editorContextRevision() && snapshot.rosterRevision() == room.rosterRevision();
    }
    public static boolean update(SetupSnapshotPayload incoming) {
        var room = ClientRoomState.view();
        if (room == null || !room.roomEpoch().equals(incoming.roomEpoch()) || !room.capabilities().editSetup()) return false;
        if (current != null && incoming.revision() <= current.revision()) return false;
        current = incoming;
        return true;
    }
    public static void clear() { current = null; }
}
