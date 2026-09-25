package net.methanium.veiled.map;

import net.minecraft.server.level.ServerLevel;
import net.methanium.veiled.world.WorldPurpose;

public record RuntimeMap(MapDefinition definition, String runtimeId, ServerLevel level, WorldPurpose purpose) {
    public PlayerSlot slot(int index) { return definition.playerSlots().get(index); }
}
