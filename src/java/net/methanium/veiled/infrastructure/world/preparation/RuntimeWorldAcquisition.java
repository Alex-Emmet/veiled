package net.methanium.veiled.infrastructure.world.preparation;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.runtime.RuntimeMap;

@FunctionalInterface
interface RuntimeWorldAcquisition {
    CompletableFuture<RuntimeMap> acquire(String id, WorldPurpose purpose, UUID owner, MapDefinition map, WorldSource source);
}
