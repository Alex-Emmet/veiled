package net.methanium.veiled.position;

import net.methanium.veiled.acoustic.AcousticRoomId;
import net.methanium.veiled.map.PositionRegion;

public sealed interface PositionConstraint permits PositionConstraint.Region, PositionConstraint.Room {
    record Region(PositionRegion region) implements PositionConstraint {}
    record Room(AcousticRoomId room) implements PositionConstraint {}
}
