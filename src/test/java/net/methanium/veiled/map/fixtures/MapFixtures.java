package net.methanium.veiled.map.fixtures;

import java.util.List;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.config.model.GameConfigs;

public final class MapFixtures {
    public static java.util.concurrent.CompletableFuture<?> submitArtifact(Object[] arguments) {
        try { return java.util.concurrent.CompletableFuture.completedFuture(((java.util.concurrent.Callable<?>) arguments[1]).call()); }
        catch (Exception failure) { return java.util.concurrent.CompletableFuture.failedFuture(failure); }
    }
    private MapFixtures() {}

    public static MapDefinition map(String id, long revision) {
        PositionRegion position = new PositionRegion(0, 64, 0, 0, 0, 1);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, id, id,
            new CircularPlayArea(0, 0, 32), position,
            List.of(new PlayerSlot(position, position)), List.of(position), GameConfigs.standard(), revision,
            new PositionRegion(0, 64, 0, 0, 0, 16));
    }

}
