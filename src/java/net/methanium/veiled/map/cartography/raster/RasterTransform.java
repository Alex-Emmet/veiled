package net.methanium.veiled.map.cartography.raster;

import static net.methanium.veiled.map.cartography.raster.PixelTile.SIZE;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.cartography.model.MapPageWindow;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class RasterTransform {
    private static final int MAX_OUTPUT_TILES = 65_536;

    private record Axis(int size, int offset, double scale, boolean translated) {
        int edge(long source) {
            long mapped = translated ? source - offset : (long) Math.ceil(source * scale);
            return (int) Math.clamp(mapped, 0, size);
        }

        int sourceCell(int cell) {
            if (translated) {
                long source = (long) cell + offset;
                return source >= 0 && source < Integer.MAX_VALUE ? (int) source : -1;
            }
            int source = (int) Math.clamp((long) Math.floor(cell / scale), 0, Integer.MAX_VALUE - 1L);
            while (source > 0 && edge(source) > cell) source--;
            while (source < Integer.MAX_VALUE - 1 && edge((long) source + 1) <= cell) source++;
            return edge((long) source + 1) > cell ? source : -1;
        }
    }

    private final Axis horizontal;
    private final Axis vertical;
    private final boolean limitSpans;

    private RasterTransform(Axis horizontal, Axis vertical, boolean limitSpans) {
        this.horizontal = horizontal;
        this.vertical = vertical;
        this.limitSpans = limitSpans;
    }

    static RasterTransform resize(int width, int height, double sx, double sy) {
        return new RasterTransform(new Axis(width, 0, sx, false), new Axis(height, 0, sy, false), true);
    }

    static RasterTransform window(MapPageWindow window) {
        return new RasterTransform(new Axis(window.width(), window.left(), 1, true),
            new Axis(window.height(), window.top(), 1, true), false);
    }

    PixelLayer.PaintedCells count(PixelLayer source) {
        return inspect(source, null);
    }

    PixelLayer apply(PixelLayer source) {
        var candidates = new TreeSet<TileAddress>();
        inspect(source, candidates);
        if (candidates.isEmpty()) return PixelLayer.empty();

        var samples = new PixelSampler(source);
        var transformed = new ArrayList<PixelTile>(candidates.size());
        int[] pixels = new int[PixelTile.CELLS];
        int[] columns = new int[SIZE];
        for (var address : candidates) {
            checkInterrupted();
            int tileX = Math.toIntExact(address.x()), tileY = Math.toIntExact(address.y());
            int left = Math.multiplyExact(tileX, SIZE), top = Math.multiplyExact(tileY, SIZE);
            int width = Math.min(SIZE, horizontal.size() - left);
            int height = Math.min(SIZE, vertical.size() - top);
            for (int x = 0; x < width; x++) columns[x] = horizontal.sourceCell(left + x);
            Arrays.fill(pixels, 0);
            boolean painted = false;
            for (int y = 0; y < height; y++) {
                int sourceY = vertical.sourceCell(top + y);
                if (sourceY < 0) continue;
                int offset = y * SIZE;
                for (int x = 0; x < width; x++) {
                    int sourceX = columns[x];
                    if (sourceX < 0) continue;
                    int color = samples.sample(sourceX, sourceY);
                    pixels[offset + x] = color;
                    painted |= color != 0;
                }
            }
            if (painted) transformed.add(PixelTile.encode(tileX, tileY, pixels));
        }
        return new PixelLayer(transformed);
    }

    private PixelLayer.PaintedCells inspect(PixelLayer source, Set<TileAddress> candidates) {
        long before = 0;
        long after = 0;
        long spans = 0;
        for (var tile : source.tiles()) {
            checkInterrupted();
            long sourceLeft = (long) tile.tileX() * SIZE;
            long sourceTop = (long) tile.tileY() * SIZE;
            if (candidates != null && !limitSpans) {
                addTiles(candidates, horizontal.edge(sourceLeft), horizontal.edge(sourceLeft + SIZE),
                    vertical.edge(sourceTop), vertical.edge(sourceTop + SIZE));
                continue;
            }
            int[] colors = tile.decode();
            for (int row = 0; row < SIZE; row++) {
                int top = vertical.edge(sourceTop + row);
                int bottom = vertical.edge(sourceTop + row + 1);
                for (int column = 0; column < SIZE;) {
                    int color = colors[row * SIZE + column];
                    int end = column + 1;
                    while (end < SIZE && colors[row * SIZE + end] == color) end++;
                    if (color != 0) {
                        before = Math.addExact(before, end - column);
                        int left = horizontal.edge(sourceLeft + column);
                        int right = horizontal.edge(sourceLeft + end);
                        if (left < right && top < bottom) {
                            spans += bottom - top;
                            if (limitSpans && spans > CartographyLimits.PIXEL_SPANS) {
                                throw new IllegalArgumentException("Resized drawing exceeds the pixel span budget");
                            }
                            after = Math.addExact(after, (long) (right - left) * (bottom - top));
                            if (candidates != null) addTiles(candidates, left, right, top, bottom);
                        }
                    }
                    column = end;
                }
            }
        }
        return new PixelLayer.PaintedCells(before, after);
    }

    private static void addTiles(Set<TileAddress> candidates, int left, int right, int top, int bottom) {
        if (left >= right || top >= bottom) return;
        int lastX = (right - 1) / SIZE, lastY = (bottom - 1) / SIZE;
        for (int y = top / SIZE; y <= lastY; y++) {
            checkInterrupted();
            for (int x = left / SIZE; x <= lastX; x++) {
                candidates.add(new TileAddress(x, y));
                if (candidates.size() > MAX_OUTPUT_TILES)
                    throw new IllegalArgumentException("Transformed drawing exceeds the output tile budget");
            }
        }
    }

    static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }
}
