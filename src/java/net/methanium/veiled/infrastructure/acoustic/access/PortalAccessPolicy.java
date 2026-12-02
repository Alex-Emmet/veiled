package net.methanium.veiled.infrastructure.acoustic.access;

import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

public final class PortalAccessPolicy {
    private PortalAccessPolicy() {}

    public static boolean mayOperate(UUID playerId, AcousticRoomId occupiedRoom,
            Set<AcousticRoomId> connectedRooms, RoomOwnership ownership) {
        var owners = ownership.owners();
        for (var room : connectedRooms) {
            if (playerId.equals(owners.get(room))) return true;
        }
        if (occupiedRoom != null && connectedRooms.contains(occupiedRoom) && owners.containsKey(occupiedRoom)) return true;
        return connectedRooms.stream().noneMatch(owners::containsKey);
    }
}
