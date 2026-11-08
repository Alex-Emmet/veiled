package net.methanium.veiled.client;

import net.methanium.veiled.network.view.RoomView;

public final class ClientRoomState {
    private static volatile RoomView view;
    private static volatile long generation;
    private ClientRoomState() {}
    public static RoomView view() { return view; }
    public static long generation() { return generation; }
    public static boolean update(RoomView incoming) {
        if (view != null && (!view.roomEpoch().equals(incoming.roomEpoch()) || incoming.roomRevision() <= view.roomRevision())) return false;
        view = incoming;
        ClientBookReferenceState.authorize(incoming);
        if (!incoming.capabilities().editSetup()) ClientSetupSnapshotState.clear();
        return true;
    }
    public static void clear() { view = null; generation++; }
}
