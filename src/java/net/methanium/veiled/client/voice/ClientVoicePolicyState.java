package net.methanium.veiled.client.voice;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

public final class ClientVoicePolicyState {
    private ClientVoicePolicyState() {}
    public static boolean matchSpatialProcessingAllowed() {
        var room = ClientRoomState.view();
        return room == null || room.mode() == WaitingMode.PUBLIC_LOBBY
            || room.surface() == PlayerSurface.ACTIVE_PARTICIPANT || room.surface() == PlayerSurface.ACTIVE_OBSERVER;
    }
}
