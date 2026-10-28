package net.methanium.veiled.client.screen;

import java.util.*;
import net.methanium.veiled.map.cartography.*;

/** Index once per immutable layer; decode only visible tiles that changed. */
final class MapRasterCache {
    private PixelLayer layer;
    private Map<Integer, PixelTile> tiles = Map.of();
    private final Map<Integer, CachedTile> cached = new HashMap<>();
    private record CachedTile(PixelTile tile, List<PixelSpan> runs) {}

    List<PixelSpan> visible(PixelLayer next, MapPoint top, MapPoint bottom) {
        if (layer != next) {
            var index = new HashMap<Integer, PixelTile>();
            for (var tile : next.tiles()) {
                int key = tile.tileY() * 256 + tile.tileX();
                index.put(key, tile);
                var entry = cached.get(key);
                if (entry != null && entry.tile() != tile) {
                    if (entry.tile().equals(tile)) cached.put(key, new CachedTile(tile, entry.runs()));
                    else cached.remove(key);
                }
            }
            cached.keySet().retainAll(index.keySet());
            layer = next; tiles = index;
        }
        var result = new ArrayList<PixelSpan>();
        int left = Math.max(0, (int) Math.floor(top.x() / 32)), right = Math.min(255, (int) Math.ceil(bottom.x() / 32) - 1);
        int upper = Math.max(0, (int) Math.floor(top.y() / 32)), lower = Math.min(255, (int) Math.ceil(bottom.y() / 32) - 1);
        for (int y = upper; y <= lower; y++) for (int x = left; x <= right; x++) {
            int key = y * 256 + x;
            var tile = tiles.get(key);
            if (tile == null) continue;
            var entry = cached.get(key);
            if (entry == null) {
                entry = new CachedTile(tile, runs(tile)); cached.put(key, entry);
            }
            result.addAll(entry.runs());
        }
        return result;
    }

    private static List<PixelSpan> runs(PixelTile tile) {
        var result = new ArrayList<PixelSpan>();
        int[] cells = tile.decode();
        for (int row = 0; row < 32; row++) for (int x = 0; x < 32;) {
            int start = x, color = cells[row * 32 + x++];
            while (x < 32 && cells[row * 32 + x] == color) x++;
            if (color != 0) result.add(new PixelSpan(tile.tileX() * 32 + start, tile.tileY() * 32 + row, x - start, color));
        }
        return List.copyOf(result);
    }
}
