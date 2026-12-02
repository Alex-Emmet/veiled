package net.methanium.veiled.client.session;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;

public record SpatialWorkOwner(ClientCleanupScope scope, ClientRoomSession.Token token,
        Connection connection, UUID roomEpoch, UUID matchId, PlayerSurface surface, SpatialContextId context, long sequence) {

    public static SpatialWorkOwner capture(Minecraft client) {
        if (!client.isSameThread()) throw new IllegalStateException("Client thread required");
        var listener = client.getConnection();
        var room = ClientRoomState.view();
        var spatial = ClientSpatialState.context();
        var scope = ClientSpatialState.scope();
        if (listener == null || spatial == null || scope == null || !scope.active()) return null;
        var connection = listener.getConnection();
        var token = ClientRoomSession.token(connection);
        if (!ClientRoomSession.owns(token, connection)) return null;
        return new SpatialWorkOwner(scope, token, connection, room == null ? null : room.roomEpoch(),
            room == null ? null : room.matchId(), room == null ? null : room.surface(), spatial.id(), ClientSpatialState.sequence());
    }

    public boolean current() {
        var room = ClientRoomState.view();
        return scope.active() && ClientRoomSession.owns(token, connection)
            && Objects.equals(roomEpoch, room == null ? null : room.roomEpoch())
            && Objects.equals(matchId, room == null ? null : room.matchId())
            && surface == (room == null ? null : room.surface())
            && ClientSpatialState.matches(context, sequence);
    }
}
