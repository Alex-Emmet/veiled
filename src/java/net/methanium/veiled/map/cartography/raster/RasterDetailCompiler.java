package net.methanium.veiled.map.cartography.raster;

import java.io.IOException;
import java.util.TreeMap;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

public final class RasterDetailCompiler {
    @FunctionalInterface
    public interface Output {
        void write(int detail, PixelTile tile) throws IOException;
    }

    private RasterDetailCompiler() {}

    public static void compile(PixelLayer source, int width, int height, Runnable checkpoint, Output output) throws IOException {
        compile(source, width, height, RasterPageAddress.HISTORICAL_MAX_DETAIL, checkpoint, output);
    }

    public static void compile(PixelLayer source, int width, int height, int levels, Runnable checkpoint, Output output) throws IOException {
        if (width < 1 || width > CartographyLimits.PAGE_DIMENSION || height < 1 || height > CartographyLimits.PAGE_DIMENSION) {
            throw new IOException("Invalid cartography raster detail dimensions");
        }
        if (levels < 0 || levels > RasterPageAddress.MAX_DETAIL) throw new IOException("Invalid raster detail levels");
        if (levels == 0) return;
        var stripes = new Stripe[levels];
        for (int detail = 1; detail <= stripes.length; detail++) stripes[detail - 1] = new Stripe(detail, width, height);

        for (var tile : source.tiles()) {
            checkpoint.run();
            int[] cells = tile.decode();
            for (var stripe : stripes) stripe.sample(tile, cells, checkpoint, output);
        }
        for (var stripe : stripes) stripe.flush(checkpoint, output);
    }

    private static final class Stripe {
        private final int detail;
        private final int width;
        private final int height;
        private final int stride;
        private final TreeMap<TileAddress, int[]> tiles = new TreeMap<>();
        private long row = -1;

        Stripe(int detail, int width, int height) {
            this.detail = detail;
            this.width = width;
            this.height = height;
            stride = 1 << detail;
        }

        void sample(PixelTile tile, int[] cells, Runnable checkpoint, Output output) throws IOException {
            long left = (long) tile.tileX() * PixelTile.SIZE;
            long top = (long) tile.tileY() * PixelTile.SIZE;
            if (left >= width || top >= height) return;

            // Each detail samples a different phase of the base raster.
            int firstX = Math.floorMod(stride / 2 - left, stride);
            int firstY = Math.floorMod(stride / 2 - top, stride);
            int limitX = (int) Math.min(PixelTile.SIZE, width - left);
            int limitY = (int) Math.min(PixelTile.SIZE, height - top);
            if (firstX >= limitX || firstY >= limitY) return;

            int nextRow = tile.tileY() >> detail;
            if (nextRow != row) {
                flush(checkpoint, output);
                row = nextRow;
            }

            var address = new TileAddress(tile.tileX() >> detail, row);
            int[] pixels = tiles.get(address);
            for (int y = firstY; y < limitY; y += stride) {
                int destinationY = (int) ((top + y) / stride % PixelTile.SIZE);
                for (int x = firstX; x < limitX; x += stride) {
                    int color = cells[y * PixelTile.SIZE + x];
                    if (color == 0) continue;
                    if (pixels == null) pixels = new int[PixelTile.CELLS];
                    int destinationX = (int) ((left + x) / stride % PixelTile.SIZE);
                    pixels[destinationY * PixelTile.SIZE + destinationX] = color;
                }
            }
            if (pixels != null) tiles.put(address, pixels);
        }

        void flush(Runnable checkpoint, Output output) throws IOException {
            for (var entry : tiles.entrySet()) {
                checkpoint.run();
                var address = entry.getKey();
                output.write(detail, PixelTile.encode(Math.toIntExact(address.x()), Math.toIntExact(address.y()), entry.getValue()));
            }
            tiles.clear();
        }
    }
}
