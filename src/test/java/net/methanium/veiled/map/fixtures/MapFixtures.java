package net.methanium.veiled.map.fixtures;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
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

    public static CartographyDefinition largeCartography() {
        int[] colors = new int[PixelTile.CELLS];
        for (int cell = 0; cell < colors.length; cell++) colors[cell] = cell % 2 == 0 ? 0xFFA0513A : 0xFFD0B480;
        var tiles = new ArrayList<PixelTile>();
        for (int tile = 0; tile < 720; tile++) tiles.add(PixelTile.encode(tile % 32, tile / 32, colors));
        var page = new MapPage("base", "Base page", 1024, 1024, new MapProjection(0, 0, 0, 0, 1, 1),
            new MapDrawing(new PixelLayer(tiles), List.of()), List.of(), List.of());
        return new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
    }
}
