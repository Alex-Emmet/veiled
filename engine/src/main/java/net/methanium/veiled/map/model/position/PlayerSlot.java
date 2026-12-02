package net.methanium.veiled.map.model.position;

import java.util.UUID;

public record PlayerSlot(PositionRegion house, PositionRegion meetingSeat, UUID rowId) {
    public PlayerSlot(PositionRegion house, PositionRegion meetingSeat) {
        this(house, meetingSeat, null);
    }
}
