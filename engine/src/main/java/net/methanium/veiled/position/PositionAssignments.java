package net.methanium.veiled.position;

import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.model.position.PositionRegion;

public final class PositionAssignments {
    private PositionAssignments() {}

    public static PositionAssignment free(PositionKind kind, PositionRegion region) {
        return new PositionAssignment(kind, region, new PositionConstraint.Region(region), ContainmentMode.NONE);
    }

    public static PositionAssignment containAfterArrival(PositionKind kind, PositionRegion region) {
        return new PositionAssignment(kind, region, new PositionConstraint.Region(region), ContainmentMode.AFTER_ARRIVAL);
    }

    public static PositionAssignment meetingArea(PositionRegion region) {
        return new PositionAssignment(PositionKind.FREE, region,
            new PositionConstraint.Horizontal(region.horizontalRegion()), ContainmentMode.IMMEDIATE);
    }

    // Published-room containment still dispatches to the legacy room checks and immediate restoration.
    public static PositionAssignment hardRoom(PositionKind kind, PositionRegion target, AcousticRoomId room) {
        return new PositionAssignment(kind, target, new PositionConstraint.Room(room), ContainmentMode.IMMEDIATE);
    }
}
