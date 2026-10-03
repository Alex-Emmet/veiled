package net.methanium.veiled.position;

import net.methanium.veiled.acoustic.AcousticRoomId;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.map.PositionRegion;

public final class PositionAssignments {
    private PositionAssignments() {}
    public static PositionAssignment free(PositionKind kind, PositionRegion region) {
        return new PositionAssignment(kind, region, new PositionConstraint.Region(region), PositionLockMode.NONE);
    }
    public static PositionAssignment corrective(PositionKind kind, PositionRegion region) {
        return new PositionAssignment(kind, region, new PositionConstraint.Region(region), PositionLockMode.CORRECTIVE);
    }
    public static PositionAssignment hardRoom(PositionKind kind, PositionRegion target, AcousticRoomId room) {
        return new PositionAssignment(kind, target, new PositionConstraint.Room(room), PositionLockMode.HARD);
    }
}
