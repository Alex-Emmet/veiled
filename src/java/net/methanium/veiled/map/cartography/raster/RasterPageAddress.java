package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.validation.CartographyLimits;

public record RasterPageAddress(int x, int y, int detail) {
    public static final int HISTORICAL_MAX_DETAIL = 8;
    public static final int MAX_DETAIL = 25;

    public RasterPageAddress {
        if (detail < 0 || detail > MAX_DETAIL) throw new IllegalArgumentException("Invalid raster detail");
        int end = Math.ceilDiv(CartographyLimits.PAGE_DIMENSION, PixelTile.SIZE << detail);
        if (x < 0 || x >= end || y < 0 || y >= end) throw new IllegalArgumentException("Invalid raster address");
    }

    public int side() { return PixelTile.SIZE << detail; }

    public PixelTile read(PixelLayer source) {
        if (detail == 0) return source.tile(x, y);
        var index = source.details();
        if (index != null && detail <= index.maxDetail()) return index.tile(this);

        int stride = 1 << detail;
        long originX = (long) x * side();
        long originY = (long) y * side();
        int[] result = null;
        for (int row = 0; row < PixelTile.SIZE;) {
            long sourceY = originY + row * stride + stride / 2;
            int localY = (int) (sourceY % PixelTile.SIZE);
            int rows = Math.min(PixelTile.SIZE - row, Math.ceilDiv(PixelTile.SIZE - localY, stride));
            for (int column = 0; column < PixelTile.SIZE;) {
                long sourceX = originX + column * stride + stride / 2;
                int localX = (int) (sourceX % PixelTile.SIZE);
                int columns = Math.min(PixelTile.SIZE - column, Math.ceilDiv(PixelTile.SIZE - localX, stride));
                var tile = source.tile(Math.toIntExact(sourceX / PixelTile.SIZE), Math.toIntExact(sourceY / PixelTile.SIZE));
                if (tile != null) {
                    int[] cells = tile.decode();
                    for (int i = 0; i < rows; i++) {
                        for (int j = 0; j < columns; j++) {
                            int color = cells[(localY + i * stride) * PixelTile.SIZE + localX + j * stride];
                            if (color != 0) {
                                if (result == null) result = new int[PixelTile.CELLS];
                                result[(row + i) * PixelTile.SIZE + column + j] = color;
                            }
                        }
                    }
                }
                column += columns;
            }
            row += rows;
        }
        return result == null ? null : PixelTile.encode(x, y, result);
    }
}
