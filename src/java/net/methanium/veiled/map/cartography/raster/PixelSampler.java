package net.methanium.veiled.map.cartography.raster;

import java.util.LinkedHashMap;

final class PixelSampler {
    private static final int CACHE_TILES = 64;
    private static final int[] EMPTY = new int[PixelTile.CELLS];

    private final PixelLayer layer;
    private final LinkedHashMap<TileAddress, int[]> cache = new LinkedHashMap<>(CACHE_TILES, 0.75f, true);
    private int previousX = -1;
    private int previousY = -1;
    private int[] previous;

    PixelSampler(PixelLayer layer) {
        this.layer = layer;
    }

    int sample(int x, int y) {
        int tileX = x / PixelTile.SIZE, tileY = y / PixelTile.SIZE;
        if (tileX != previousX || tileY != previousY) {
            var key = new TileAddress(tileX, tileY);
            var cells = cache.get(key);
            if (cells == null) {
                var tile = layer.tile(tileX, tileY);
                cells = tile == null ? EMPTY : tile.decode();
                if (cache.size() >= CACHE_TILES) cache.pollFirstEntry();
                cache.put(key, cells);
            }
            previousX = tileX;
            previousY = tileY;
            previous = cells;
        }
        return previous[(y % PixelTile.SIZE) * PixelTile.SIZE + x % PixelTile.SIZE];
    }
}
