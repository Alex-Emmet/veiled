package net.methanium.veiled.position;

import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.map.model.position.PositionRegion;

public sealed interface PositionConstraint permits PositionConstraint.Region, PositionConstraint.Room {
    record Region(PositionRegion region) implements PositionConstraint {}
    record Room(AcousticRoomId room) implements PositionConstraint {}
}
