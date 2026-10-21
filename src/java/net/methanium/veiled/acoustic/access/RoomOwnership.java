package net.methanium.veiled.acoustic.access;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.acoustic.AcousticRoomId;
import net.methanium.veiled.game.GameSession;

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
