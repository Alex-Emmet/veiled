package net.methanium.veiled.map.cartography;

import java.util.*;

public record PixelLayer(List<PixelTile> tiles) {
    public PixelLayer {
        tiles = List.copyOf(tiles);
        var keys = new HashSet<Integer>();
        for (var tile : tiles) if (!keys.add(key(tile.tileX(), tile.tileY())))
            throw new IllegalArgumentException("Duplicate pixel tile");
    }
    public static PixelLayer empty() { return new PixelLayer(List.of()); }
    public int sample(int x, int y) {
        if (x < 0 || y < 0) return 0;
        for (var tile : tiles) if (tile.tileX() == x / PixelTile.SIZE && tile.tileY() == y / PixelTile.SIZE)
            return tile.decode()[y % PixelTile.SIZE * PixelTile.SIZE + x % PixelTile.SIZE];
        return 0;
    }
    private static int key(int x, int y) { return y * 256 + x; }

    /** Changed tiles only. A transparent tile deletes an earlier tile. */
    public PixelLayer difference(PixelLayer previous) {
        var old = new HashMap<Integer, PixelTile>();
        previous.tiles.forEach(tile -> old.put(key(tile.tileX(), tile.tileY()), tile));
        var updates = new ArrayList<PixelTile>();
        for (var tile : tiles) if (!tile.equals(old.remove(key(tile.tileX(), tile.tileY())))) updates.add(tile);
        for (var tile : old.values()) updates.add(PixelTile.encode(tile.tileX(), tile.tileY(), new int[PixelTile.CELLS]));
        updates.sort(Comparator.comparingInt(PixelTile::tileY).thenComparingInt(PixelTile::tileX));
        return new PixelLayer(updates);
    }

    public PixelLayer patch(PixelLayer updates) {
        var result = new TreeMap<Integer, PixelTile>();
        tiles.forEach(tile -> result.put(key(tile.tileX(), tile.tileY()), tile));
        for (var tile : updates.tiles) {
            int key = key(tile.tileX(), tile.tileY());
            if (Arrays.stream(tile.decode()).allMatch(color -> color == 0)) result.remove(key);
            else result.put(key, tile);
        }
        return new PixelLayer(new ArrayList<>(result.values()));
    }

    /** Copies only touched tiles. Empty tiles are dropped, including after erasing. */
    public PixelLayer paint(List<PixelSpan> spans, int width, int height) {
        var result = new TreeMap<Integer, PixelTile>();
        tiles.forEach(tile -> result.put(key(tile.tileX(), tile.tileY()), tile));
        var changed = new HashMap<Integer, int[]>();
        for (var span : spans) {
            if (span.x() + span.length() > width || span.y() >= height) throw new IllegalArgumentException("Paint outside page");
            for (int x = span.x(); x < span.x() + span.length();) {
                int tileX = x / PixelTile.SIZE, tileY = span.y() / PixelTile.SIZE, key = key(tileX, tileY);
                int[] cells = changed.computeIfAbsent(key, ignored -> result.containsKey(key) ? result.get(key).decode() : new int[PixelTile.CELLS]);
                int end = Math.min(span.x() + span.length(), (tileX + 1) * PixelTile.SIZE);
                int offset = span.y() % PixelTile.SIZE * PixelTile.SIZE + x % PixelTile.SIZE;
                Arrays.fill(cells, offset, offset + end - x, span.color()); x = end;
            }
        }
        changed.forEach((key, cells) -> {
            if (Arrays.stream(cells).allMatch(color -> color == 0)) result.remove(key);
            else result.put(key, PixelTile.encode(key % 256, key / 256, cells));
        });
        return new PixelLayer(new ArrayList<>(result.values()));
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
}
