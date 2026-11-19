package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.*;

public record PixelLayer(List<PixelTile> tiles) {
    public PixelLayer {
        tiles = tiles instanceof PixelTileStore ? tiles : new PixelTileStore(tiles);
    }
    public static PixelLayer empty() { return new PixelLayer(List.of()); }
    public int sample(int x, int y) {
        if (x < 0 || y < 0) return 0;
        var tile = tile(x / PixelTile.SIZE, y / PixelTile.SIZE);
        return tile == null ? 0 : tile.decode()[y % PixelTile.SIZE * PixelTile.SIZE + x % PixelTile.SIZE];
    }
    public PixelTile tile(int x, int y) { return ((PixelTileStore) tiles).tile(x, y); }
    private static int key(int x, int y) { return y * 256 + x; }

    /** Changed tiles only. A transparent tile deletes an earlier tile. */
    public PixelLayer difference(PixelLayer previous) {
        return new PixelLayer(((PixelTileStore) tiles).difference((PixelTileStore) previous.tiles));
    }

    public PixelLayer patch(PixelLayer updates) {
        var result = new HashMap<Integer, PixelTile>();
        for (var tile : updates.tiles) {
            int key = key(tile.tileX(), tile.tileY());
            if (Arrays.stream(tile.decode()).allMatch(color -> color == 0)) result.put(key, null);
            else result.put(key, tile);
        }
        return new PixelLayer(((PixelTileStore) tiles).patch(result));
    }

    /** Copies only touched tiles. Empty tiles are dropped, including after erasing. */
    public PixelLayer paint(List<PixelSpan> spans, int width, int height) {
        var result = new HashMap<Integer, PixelTile>();
        var changed = new HashMap<Integer, int[]>();
        for (var span : spans) {
            if (span.x() + span.length() > width || span.y() >= height) throw new IllegalArgumentException("Paint outside page");
            for (int x = span.x(); x < span.x() + span.length();) {
                int tileX = x / PixelTile.SIZE, tileY = span.y() / PixelTile.SIZE, key = key(tileX, tileY);
                int[] cells = changed.computeIfAbsent(key, ignored -> tile(tileX, tileY) == null ? new int[PixelTile.CELLS] : tile(tileX, tileY).decode());
                int end = Math.min(span.x() + span.length(), (tileX + 1) * PixelTile.SIZE);
                int offset = span.y() % PixelTile.SIZE * PixelTile.SIZE + x % PixelTile.SIZE;
                Arrays.fill(cells, offset, offset + end - x, span.color()); x = end;
            }
        }
        changed.forEach((key, cells) -> {
            if (Arrays.stream(cells).allMatch(color -> color == 0)) result.put(key, null);
            else result.put(key, PixelTile.encode(key % 256, key / 256, cells));
        });
        return new PixelLayer(((PixelTileStore) tiles).patch(result));
    }

    public boolean inside(int width, int height) {
        for (var tile : tiles) {
            int[] cells = tile.decode();
            for (int i = 0; i < cells.length; i++) if (cells[i] != 0
                    && (tile.tileX() * 32 + i % 32 >= width || tile.tileY() * 32 + i / 32 >= height)) return false;
        }
        return true;
    }

    /** Sparse nearest-neighbor resampling. A crop passes unit scale and keeps calibration unchanged. */
    public PixelLayer resize(int width, int height, double sx, double sy) {
        var spans = new ArrayList<PixelSpan>();
        for (var tile : tiles) {
            int[] colors = tile.decode();
            for (int row = 0; row < PixelTile.SIZE; row++) for (int column = 0; column < PixelTile.SIZE;) {
                int color = colors[row * PixelTile.SIZE + column], end = column + 1;
                while (end < PixelTile.SIZE && colors[row * PixelTile.SIZE + end] == color) end++;
                if (color != 0) {
                    int left = (int) Math.ceil((tile.tileX() * PixelTile.SIZE + column) * sx);
                    int right = Math.min(width, (int) Math.ceil((tile.tileX() * PixelTile.SIZE + end) * sx));
                    int top = (int) Math.ceil((tile.tileY() * PixelTile.SIZE + row) * sy);
                    int bottom = Math.min(height, (int) Math.ceil((tile.tileY() * PixelTile.SIZE + row + 1) * sy));
                    if (left < right) for (int y = top; y < bottom; y++) {
                        if (spans.size() >= CartographyLimits.PIXEL_SPANS) throw new IllegalArgumentException("Resized drawing exceeds the pixel span budget");
                        spans.add(new PixelSpan(left, y, right - left, color));
                    }
                }
                column = end;
            }
        }
        return empty().paint(spans, width, height);
    }

    /** Moves existing cells without scaling them, cropping only cells outside the new window. */
    public PixelLayer window(MapPageWindow window) {
        var destination = new HashMap<Integer, int[]>();
        for (var tile : tiles) {
            int[] source = tile.decode();
            for (int localY = 0; localY < PixelTile.SIZE; localY++) {
                int newY = tile.tileY() * PixelTile.SIZE + localY - window.top();
                if (newY < 0 || newY >= window.height()) continue;
                for (int localX = 0; localX < PixelTile.SIZE; localX++) {
                    int color = source[localY * PixelTile.SIZE + localX];
                    int newX = tile.tileX() * PixelTile.SIZE + localX - window.left();
                    if (color == 0 || newX < 0 || newX >= window.width()) continue;
                    int tileX = newX / PixelTile.SIZE, tileY = newY / PixelTile.SIZE;
                    int[] cells = destination.computeIfAbsent(key(tileX, tileY), ignored -> new int[PixelTile.CELLS]);
                    cells[newY % PixelTile.SIZE * PixelTile.SIZE + newX % PixelTile.SIZE] = color;
                }
            }
        }
        var result = new ArrayList<PixelTile>();
        destination.forEach((tileKey, cells) -> result.add(PixelTile.encode(tileKey % 256, tileKey / 256, cells)));
        return new PixelLayer(result);
    }
}
