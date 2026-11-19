package net.methanium.veiled.position;

import java.util.Map;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

public record RuntimePositionPlan(Map<Integer, AcousticRoomId> houseRooms) {
    public RuntimePositionPlan { houseRooms = Map.copyOf(houseRooms); }
    public AcousticRoomId houseRoom(int slot) {
        AcousticRoomId room = houseRooms.get(slot);
        if (room == null) throw new IllegalStateException("No night room for slot " + slot);
        return room;
    }
}
