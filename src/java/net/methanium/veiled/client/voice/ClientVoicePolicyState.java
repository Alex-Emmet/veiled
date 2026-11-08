package net.methanium.veiled.client.voice;

import net.methanium.veiled.client.ClientRoomState;
import net.methanium.veiled.network.view.*;

public final class ClientVoicePolicyState {
    private ClientVoicePolicyState() {}
    public static boolean matchSpatialProcessingAllowed() {
        var room = ClientRoomState.view();
        return room == null || room.mode() == WaitingMode.PUBLIC_LOBBY
            || room.surface() == PlayerSurface.ACTIVE_PARTICIPANT || room.surface() == PlayerSurface.ACTIVE_OBSERVER;
    }
}
