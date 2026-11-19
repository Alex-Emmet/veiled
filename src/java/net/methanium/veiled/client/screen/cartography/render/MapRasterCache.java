package net.methanium.veiled.client.screen.cartography.render;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.client.screen.*;

import java.util.*;

/** Index once per immutable layer; decode only visible tiles that changed. */
final class MapRasterCache {
    private final Map<Integer, CachedTile> cached = new HashMap<>();
    private record CachedTile(PixelTile tile, List<PixelSpan> runs) {}

    List<PixelSpan> visible(PixelLayer next, MapPoint top, MapPoint bottom) {
        var result = new ArrayList<PixelSpan>();
        int left = Math.max(0, (int) Math.floor(top.x() / 32)), right = Math.min(255, (int) Math.ceil(bottom.x() / 32) - 1);
        int upper = Math.max(0, (int) Math.floor(top.y() / 32)), lower = Math.min(255, (int) Math.ceil(bottom.y() / 32) - 1);
        for (int y = upper; y <= lower; y++) for (int x = left; x <= right; x++) {
            int key = y * 256 + x;
            var tile = next.tile(x, y);
            if (tile == null) continue;
            var entry = cached.get(key);
            if (entry == null || !entry.tile().equals(tile)) {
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
