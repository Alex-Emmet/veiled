package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.*;

public record PixelLayer(List<PixelTile> tiles) {
    private static final long MAX_PAINT_CELLS = (long) CartographyLimits.HISTORICAL_PAGE_DIMENSION
        * CartographyLimits.HISTORICAL_PAGE_DIMENSION;

    public interface DetailIndex {
        PixelTile tile(RasterPageAddress address);
        int entries(int detail);
        default int maxDetail() { return 8; }
    }

    public PixelLayer {
        tiles = tiles instanceof PixelTileStore ? tiles : new PixelTileStore(tiles);
    }
    public static PixelLayer indexed(List<PixelTile> tiles, int[] coordinates, long encodedBytes) {
        return new PixelLayer(PixelTileStore.indexed(tiles, coordinates, encodedBytes));
    }
    public static PixelLayer indexed(List<PixelTile> tiles, int[] rowStarts,
            java.util.function.IntUnaryOperator coordinates, long encodedBytes) {
        return indexed(tiles, rowStarts, coordinates, encodedBytes, null);
    }
    public static PixelLayer indexed(List<PixelTile> tiles, int[] rowStarts,
            java.util.function.IntUnaryOperator coordinates, long encodedBytes, DetailIndex details) {
        return new PixelLayer(PixelTileStore.indexed(tiles, rowStarts, coordinates, encodedBytes, details));
    }
    public static PixelLayer indexed(List<PixelTile> tiles, java.util.function.IntFunction<TileAddress> coordinates,
            long encodedBytes, DetailIndex details) {
        return new PixelLayer(PixelTileStore.indexed(tiles, coordinates, encodedBytes, details));
    }
    public DetailIndex details() { return ((PixelTileStore) tiles).details(); }
    public boolean resident() { return ((PixelTileStore) tiles).resident(); }
    public long encodedBytes() { return ((PixelTileStore) tiles).encodedBytes(); }
    public static PixelLayer empty() { return new PixelLayer(List.of()); }
    public int sample(int x, int y) {
        if (x < 0 || y < 0) return 0;
        var tile = tile(x / PixelTile.SIZE, y / PixelTile.SIZE);
        return tile == null ? 0 : tile.decode()[y % PixelTile.SIZE * PixelTile.SIZE + x % PixelTile.SIZE];
    }
    public PixelTile tile(int x, int y) { return ((PixelTileStore) tiles).tile(x, y); }

    /** Changed tiles only. A transparent tile deletes an earlier tile. */
    public PixelLayer difference(PixelLayer previous) {
        return new PixelLayer(((PixelTileStore) tiles).difference((PixelTileStore) previous.tiles));
    }

    public PixelLayer patch(PixelLayer updates) {
        var result = new HashMap<TileAddress, PixelTile>();
        for (var tile : updates.tiles) {
            var key = tile.address();
            if (Arrays.stream(tile.decode()).allMatch(color -> color == 0)) result.put(key, null);
            else result.put(key, tile);
        }
        return new PixelLayer(((PixelTileStore) tiles).patch(result));
    }

    /** Copies only touched tiles. Empty tiles are dropped, including after erasing. */
    public PixelLayer paint(List<PixelSpan> spans, int width, int height) {
        return paint(spans, width, height, RasterTransform::checkInterrupted);
    }

    public PixelLayer paint(List<PixelSpan> spans, int width, int height, Runnable checkpoint) {
        var bands = new HashMap<Integer, List<PixelSpan>>();
        long cells = 0;
        for (var span : spans) {
            if (span.x() + span.length() > width || span.y() >= height) throw new IllegalArgumentException("Paint outside page");
            cells += span.length();
            if (cells > MAX_PAINT_CELLS) throw new IllegalArgumentException("Paint exceeds the pixel budget");
            bands.computeIfAbsent(span.y() / PixelTile.SIZE, ignored -> new ArrayList<>()).add(span);
        }
        var result = new HashMap<TileAddress, PixelTile>();
        for (var band : bands.entrySet()) paintBand(band.getKey(), band.getValue(), result, checkpoint);
        return new PixelLayer(((PixelTileStore) tiles).patch(result));
    }

    private void paintBand(int tileY, List<PixelSpan> spans, Map<TileAddress, PixelTile> result, Runnable checkpoint) {
        checkpoint.run();
        var changed = new HashMap<Integer, int[]>();
        for (var span : spans) {
            int limit = span.x() + span.length();
            for (int x = span.x(); x < limit;) {
                int tileX = x / PixelTile.SIZE;
                int[] cells = changed.get(tileX);
                if (cells == null) {
                    var previous = tile(tileX, tileY);
                    cells = previous == null ? new int[PixelTile.CELLS] : previous.decode();
                    changed.put(tileX, cells);
                }
                int end = Math.min(limit, (tileX + 1) * PixelTile.SIZE);
                int offset = span.y() % PixelTile.SIZE * PixelTile.SIZE + x % PixelTile.SIZE;
                Arrays.fill(cells, offset, offset + end - x, span.color());
                x = end;
            }
        }
        for (var tile : changed.entrySet()) {
            int tileX = tile.getKey();
            int[] cells = tile.getValue();
            result.put(new TileAddress(tileX, tileY),
                Arrays.stream(cells).allMatch(color -> color == 0) ? null : PixelTile.encode(tileX, tileY, cells));
        }
    }

    public boolean inside(int width, int height, PixelLayer previous) {
        PixelTileStore old = previous == null ? null : (PixelTileStore) previous.tiles;
        return ((PixelTileStore) tiles).changedTilesMatch(old, tile -> inside(tile, width, height));
    }

    private static boolean inside(PixelTile tile, int width, int height) {
        int left = tile.tileX() * PixelTile.SIZE;
        int top = tile.tileY() * PixelTile.SIZE;
        if (left + PixelTile.SIZE <= width && top + PixelTile.SIZE <= height) return true;
        int[] cells = tile.decode();
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] != 0 && (left + i % PixelTile.SIZE >= width || top + i / PixelTile.SIZE >= height)) return false;
        }
        return true;
    }

    public record PaintedCells(long before, long after) {}

    public PixelLayer resize(int width, int height, double sx, double sy) {
        return RasterTransform.resize(width, height, sx, sy).apply(this);
    }

    public PaintedCells countResized(int width, int height, double sx, double sy) {
        return RasterTransform.resize(width, height, sx, sy).count(this);
    }

    public PixelLayer window(MapPageWindow window) {
        return RasterTransform.window(window).apply(this);
    }

    public PaintedCells countWindow(MapPageWindow window) {
        return RasterTransform.window(window).count(this);
    }
}
