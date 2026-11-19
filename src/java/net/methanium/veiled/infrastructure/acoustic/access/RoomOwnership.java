package net.methanium.veiled.infrastructure.acoustic.access;

import net.methanium.veiled.game.session.state.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.game.session.state.GameSession;

public record RoomOwnership(Map<AcousticRoomId, UUID> owners) {
    public RoomOwnership { owners = Map.copyOf(owners); }

    public static RoomOwnership from(GameSession session) {
        var owners = new HashMap<AcousticRoomId, UUID>();
        for (var player : session.players()) {
            if (player.seatIndex() < 0) continue;
            var room = session.runtimePositions().houseRoom(player.seatIndex());
            if (owners.putIfAbsent(room, player.id()) != null)
                throw new IllegalStateException("Multiple players own night room " + room);
        }
        return new RoomOwnership(owners);
    }
}
