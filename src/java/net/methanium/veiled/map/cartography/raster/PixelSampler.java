package net.methanium.veiled.map.cartography.raster;

import java.util.LinkedHashMap;

final class PixelSampler {
    private static final int CACHE_TILES = 64;
    private static final int[] EMPTY = new int[PixelTile.CELLS];

    private final PixelLayer layer;
    private final LinkedHashMap<Integer, int[]> cache = new LinkedHashMap<>(CACHE_TILES, 0.75f, true);
    private int previousKey = -1;
    private int[] previous;

    PixelSampler(PixelLayer layer) {
        this.layer = layer;
    }

    int sample(int x, int y) {
        int key = (y / PixelTile.SIZE) * 256 + x / PixelTile.SIZE;
        if (key != previousKey) {
            var cells = cache.get(key);
            if (cells == null) {
                var tile = layer.tile(x / PixelTile.SIZE, y / PixelTile.SIZE);
                cells = tile == null ? EMPTY : tile.decode();
                if (cache.size() >= CACHE_TILES) cache.pollFirstEntry();
                cache.put(key, cells);
            }
            previousKey = key;
            previous = cells;
        }
        return previous[(y % PixelTile.SIZE) * PixelTile.SIZE + x % PixelTile.SIZE];
    }
}
