package net.methanium.veiled.map.cartography.raster;

import java.io.IOException;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

public final class RasterDetailCompiler {
    @FunctionalInterface
    public interface Output {
        void write(int detail, PixelTile tile) throws IOException;
    }

    private RasterDetailCompiler() {}

    public static void compile(PixelLayer source, int width, int height, Runnable checkpoint, Output output) throws IOException {
        if (width < 1 || width > CartographyLimits.PAGE_DIMENSION || height < 1 || height > CartographyLimits.PAGE_DIMENSION) {
            throw new IOException("Invalid cartography raster detail dimensions");
        }
        var stripes = new Stripe[RasterPageAddress.MAX_DETAIL];
        for (int detail = 1; detail <= stripes.length; detail++) stripes[detail - 1] = new Stripe(detail, width, height);

        for (var tile : source.tiles()) {
            checkpoint.run();
            int[] cells = tile.decode();
            for (var stripe : stripes) stripe.sample(tile, cells, output);
        }
        for (var stripe : stripes) stripe.flush(output);
    }

    private static final class Stripe {
        private final int detail;
        private final int width;
        private final int height;
        private final int stride;
        private final int[][] columns;
        private int row = -1;

        Stripe(int detail, int width, int height) {
            this.detail = detail;
            this.width = width;
            this.height = height;
            stride = 1 << detail;
            columns = new int[Math.ceilDiv(width, PixelTile.SIZE * stride)][];
        }

        void sample(PixelTile tile, int[] cells, Output output) throws IOException {
            int left = tile.tileX() * PixelTile.SIZE;
            int top = tile.tileY() * PixelTile.SIZE;
            if (left >= width || top >= height) return;

            // Each detail samples a different phase of the base raster.
            int firstX = Math.floorMod(stride / 2 - left, stride);
            int firstY = Math.floorMod(stride / 2 - top, stride);
            int limitX = Math.min(PixelTile.SIZE, width - left);
            int limitY = Math.min(PixelTile.SIZE, height - top);
            if (firstX >= limitX || firstY >= limitY) return;

            int nextRow = tile.tileY() >> detail;
            if (nextRow != row) {
                flush(output);
                row = nextRow;
            }

            int column = tile.tileX() >> detail;
            int[] pixels = columns[column];
            for (int y = firstY; y < limitY; y += stride) {
                int destinationY = (top + y) / stride % PixelTile.SIZE;
                for (int x = firstX; x < limitX; x += stride) {
                    int color = cells[y * PixelTile.SIZE + x];
                    if (color == 0) continue;
                    if (pixels == null) pixels = new int[PixelTile.CELLS];
                    int destinationX = (left + x) / stride % PixelTile.SIZE;
                    pixels[destinationY * PixelTile.SIZE + destinationX] = color;
                }
            }
            columns[column] = pixels;
        }

        void flush(Output output) throws IOException {
            for (int x = 0; x < columns.length; x++) {
                int[] pixels = columns[x];
                if (pixels == null) continue;
                output.write(detail, PixelTile.encode(x, row, pixels));
                columns[x] = null;
            }
        }
    }
}
