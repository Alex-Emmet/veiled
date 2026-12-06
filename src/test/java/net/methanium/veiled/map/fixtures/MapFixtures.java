package net.methanium.veiled.map.fixtures;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;
import net.methanium.veiled.map.validation.StaticOpticalEvidence;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;

public final class MapFixtures {
    public record OpticalArena(MapDefinition map, StaticOpticalEvidence evidence) {}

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

    public static MapDefinition portableArena(String mapId, String displayName, long revision) {
        var house = new PositionRegion(9.5, 5, 8.5, 0, 0, .25);
        var seat = new PositionRegion(8.5, 5, 8.5, 0, 0, .25);
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, mapId, displayName, "terrain",
            new CircularPlayArea(8.5, 8.5, 5), new VerticalPlayBounds(0, 12),
            new PositionRegion(7.5, 5, 8.5, 0, 0, .25), List.of(new PlayerSlot(house, seat)),
            List.of(new PositionRegion(8.5, 5, 9.5, 0, 0, .25)), GameConfigs.standard(), revision,
            new PositionRegion(8.5, 5, 8.5, 0, 0, 2), null, 4);
    }

    public static OpticalArena portableOpticalArena() {
        var map = portableArena("optical", "Optical metadata", 7);
        var palette = new MapOpticalPaletteValidator(map.playArea(), map.verticalBounds().minY(), map.verticalBounds().maxY());
        palette.beginSection(0, 0, 0);
        var inside = new BlockPos(8, 5, 8);
        var outside = new BlockPos(0, 5, 0);
        var air = Blocks.AIR.defaultBlockState();
        var light = Blocks.GLOWSTONE.defaultBlockState();
        for (var position : BlockPos.betweenClosed(0, 0, 0, 15, 15, 15)) {
            var state = position.equals(inside) || position.equals(outside) ? light : air;
            palette.accept(position.getX(), position.getY(), position.getZ(), state);
        }
        palette.finishSection(ByteBuffer.wrap(new byte[] {1}));
        return new OpticalArena(map, Objects.requireNonNull(palette.report().staticEvidence(), "Missing fixture optical capture"));
    }

    public static AcousticTopology portableArenaAcoustics(MapDefinition map) {
        var house = map.playerSlots().getFirst().house();
        var grid = new AcousticGrid(8, 10, 4, 6, 7, 9);
        AcousticTestGrid.set(grid, BlockPos.containing(house.x(), house.y(), house.z()), AcousticCellType.AIR);
        return AcousticTestGrid.topology(grid);
    }

    public static AcousticSectionSnapshot portableArenaFloor() {
        var cells = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) cells.set(x, 4, z, Blocks.STONE.defaultBlockState());
        }
        return new AcousticSectionSnapshot(cells);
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
