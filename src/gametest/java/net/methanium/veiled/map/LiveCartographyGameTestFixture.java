package net.methanium.veiled.map;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.assembly.ServerStorageServices;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

public final class LiveCartographyGameTestFixture {
    private static final String MAP_ID = "live-cartography-fixture";

    private LiveCartographyGameTestFixture() {}

    public static String installLegacyPreview(GameManager manager, String name, CartographyDefinition book) {
        var store = new MapStore(ServerStorageServices.paths(null).mapsDir());
        var origin = new PositionRegion(0, 80, 0, 0, 0, 1);
        String id = "cartography_preview_" + UUID.randomUUID().toString().replace("-", "");
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, name, id, new CircularPlayArea(0, 0, 3),
            new VerticalPlayBounds(70, 90), origin, List.of(new PlayerSlot(origin, origin)), List.of(origin),
            GameConfigs.standard(), 1, origin, book);
        try {
            store.save(definition);
            manager.maps().installScoped(store.loadAll(), id);
            return id;
        } catch (IOException failure) {
            throw new AssertionError("Could not install the waiting cartography fixture", failure);
        }
    }

    public static CartographyDefinition reopen(MinecraftServer server, PositionRegion spawn, CartographyDefinition book) {
        var side = 32;
        var tiles = new ArrayList<PixelTile>(side * side);
        int[] cells = new int[PixelTile.CELLS];
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                for (int cell = 0; cell < cells.length; cell++) {
                    cells[cell] = 0xFF000000 | ((x * 131 + y * 37 + cell * 513) & 0xFFFFFF);
                }
                tiles.add(PixelTile.encode(x, y, cells));
            }
        }

        var raster = new PixelLayer(tiles);
        if (raster.encodedBytes() <= CartographyLimits.DOCUMENT_BYTES) {
            throw new AssertionError("Live fixture did not cross the legacy transfer limit");
        }
        var original = book.pages().getLast();
        var interior = new MapPage(original.id(), original.displayName(), side * PixelTile.SIZE, side * PixelTile.SIZE,
            original.projection(), new MapDrawing(raster, List.of(new MapElement.Label("interior-label", new MapPoint(500, 500),
                "Interior", 0xFFFFFFFF))), original.hotspots(), original.worldRegions());
        var source = new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(),
            List.of(book.pages().getFirst(), interior), book.palette());
        var slots = List.of(new PlayerSlot(spawn, spawn));
        var definition = new MapDefinition(MapDefinition.CURRENT_SCHEMA, MAP_ID, "Live Cartography Fixture", MAP_ID,
            new CircularPlayArea(spawn.x(), spawn.z(), 32), VerticalPlayBounds.aroundPositions(spawn, spawn, slots, List.of(spawn)),
            spawn, slots, List.of(spawn), GameConfigs.standard(), 1, spawn, source);
        var directory = server.getWorldPath(LevelResource.ROOT).resolve(MAP_ID);
        try {
            new MapStore(directory).save(definition);
            var loaded = new MapStore(directory).loadAll();
            var reopened = loaded.current().getFirst().cartography();
            var pixels = reopened.page(interior.id()).drawing().pixels();
            if (pixels.resident() || pixels.details() == null) {
                throw new AssertionError("Live fixture was not reopened with its addressed raster details");
            }
            return reopened;
        } catch (IOException failure) {
            throw new AssertionError("Could not reopen the durable live cartography fixture", failure);
        }
    }
}
