package net.methanium.veiled.infrastructure.world.api;

import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.map.model.MapDefinition;

public interface TemplateWorlds {
    WorldState templateState(MapDefinition map);
    WorldState templateState(MapDefinition map, WorldPurpose purpose);
}
