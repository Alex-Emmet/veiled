package net.methanium.veiled.map.runtime;

import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PlayerSlot;

import net.minecraft.server.level.ServerLevel;
import net.methanium.veiled.infrastructure.world.WorldPurpose;

public record RuntimeMap(MapDefinition definition, String runtimeId, ServerLevel level, WorldPurpose purpose) {
    public PlayerSlot slot(int index) { return definition.playerSlots().get(index); }
}
