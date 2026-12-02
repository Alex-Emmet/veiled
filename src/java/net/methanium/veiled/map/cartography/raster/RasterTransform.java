package net.methanium.veiled.map.cartography.raster;

import static net.methanium.veiled.map.cartography.raster.PixelTile.SIZE;
import static net.methanium.veiled.map.cartography.validation.CartographyLimits.PAGE_DIMENSION;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.cartography.model.MapPageWindow;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class RasterTransform {
    private static final int SIDE = PAGE_DIMENSION / SIZE;

    private record Axis(int size, int offset, double scale, boolean translated) {
        int edge(int source) {
            long mapped = translated ? (long) source - offset : (int) Math.ceil(source * scale);
            return (int) Math.clamp(mapped, 0, size);
        }

        int[] sourceCells() {
            var coordinates = new int[size];
            if (translated) {
                for (int cell = 0; cell < size; cell++) {
                    long source = (long) cell + offset;
                    coordinates[cell] = source >= 0 && source < PAGE_DIMENSION ? (int) source : -1;
                }
            } else {
                int source = 0;
                for (int cell = 0; cell < size; cell++) {
                    while (source < PAGE_DIMENSION && edge(source + 1) <= cell) source++;
                    coordinates[cell] = source < PAGE_DIMENSION ? source : -1;
                }
            }
            return coordinates;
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
        var candidates = new BitSet(SIDE * SIDE);
        inspect(source, candidates);
        if (candidates.isEmpty()) return PixelLayer.empty();

        int[] columns = horizontal.sourceCells();
        int[] rows = vertical.sourceCells();
        var samples = new PixelSampler(source);
        var transformed = new ArrayList<PixelTile>();
        int[] pixels = new int[PixelTile.CELLS];
        for (int tile = candidates.nextSetBit(0); tile >= 0; tile = candidates.nextSetBit(tile + 1)) {
            checkInterrupted();
            int tileX = tile % SIDE, tileY = tile / SIDE;
            int left = tileX * SIZE, top = tileY * SIZE;
            Arrays.fill(pixels, 0);
            boolean painted = false;
            for (int y = top; y < Math.min(top + SIZE, rows.length); y++) {
                int sourceY = rows[y];
                if (sourceY < 0) continue;
                int offset = (y - top) * SIZE;
                for (int x = left; x < Math.min(left + SIZE, columns.length); x++) {
                    int sourceX = columns[x];
                    if (sourceX < 0) continue;
                    int color = samples.sample(sourceX, sourceY);
                    pixels[offset + x - left] = color;
                    painted |= color != 0;
                }
            }
            if (painted) transformed.add(PixelTile.encode(tileX, tileY, pixels));
        }
        return new PixelLayer(transformed);
    }

    private PixelLayer.PaintedCells inspect(PixelLayer source, BitSet candidates) {
        long before = 0;
        long after = 0;
        long spans = 0;
        for (var tile : source.tiles()) {
            checkInterrupted();
            int sourceLeft = tile.tileX() * SIZE;
            int sourceTop = tile.tileY() * SIZE;
            if (candidates != null) {
                int left = horizontal.edge(sourceLeft), right = horizontal.edge(sourceLeft + SIZE);
                int top = vertical.edge(sourceTop), bottom = vertical.edge(sourceTop + SIZE);
                if (left < right && top < bottom) {
                    for (int y = top / SIZE; y <= (bottom - 1) / SIZE; y++) {
                        candidates.set(y * SIDE + left / SIZE, y * SIDE + (right - 1) / SIZE + 1);
                    }
                }
                if (!limitSpans) continue;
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
                        before += end - column;
                        int left = horizontal.edge(sourceLeft + column);
                        int right = horizontal.edge(sourceLeft + end);
                        if (left < right && top < bottom) {
                            spans += bottom - top;
                            if (limitSpans && spans > CartographyLimits.PIXEL_SPANS) {
                                throw new IllegalArgumentException("Resized drawing exceeds the pixel span budget");
                            }
                            after += (long) (right - left) * (bottom - top);
                        }
                    }
                    column = end;
                }
            }
        }
        return new PixelLayer.PaintedCells(before, after);
    }

    static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }
}
