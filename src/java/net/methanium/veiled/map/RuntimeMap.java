package net.methanium.veiled.map;

import net.minecraft.server.level.ServerLevel;

public record RuntimeMap(MapDefinition definition, String runtimeId, ServerLevel level) {
    public PlayerSlot slot(int index) { return definition.playerSlots().get(index); }
}
