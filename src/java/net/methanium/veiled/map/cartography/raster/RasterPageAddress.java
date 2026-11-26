package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.validation.CartographyLimits;

public record RasterPageAddress(int x, int y, int detail) {
    public static final int MAX_DETAIL = Integer.numberOfTrailingZeros(CartographyLimits.PAGE_DIMENSION / PixelTile.SIZE);

    public RasterPageAddress {
        if (detail < 0 || detail > MAX_DETAIL) throw new IllegalArgumentException("Invalid raster detail");
        int end = CartographyLimits.PAGE_DIMENSION / (PixelTile.SIZE << detail);
        if (x < 0 || x >= end || y < 0 || y >= end) throw new IllegalArgumentException("Invalid raster address");
    }

    public int side() { return PixelTile.SIZE << detail; }

    public PixelTile read(PixelLayer source) {
        if (detail == 0) return source.tile(x, y);
        var index = source.details();
        if (index != null) return index.tile(this);

        int stride = 1 << detail;
        int originX = x * side();
        int originY = y * side();
        int[] result = null;
        for (int row = 0; row < PixelTile.SIZE;) {
            int sourceY = originY + row * stride + stride / 2;
            int rows = Math.min(PixelTile.SIZE - row, (PixelTile.SIZE - sourceY % PixelTile.SIZE + stride - 1) / stride);
            for (int column = 0; column < PixelTile.SIZE;) {
                int sourceX = originX + column * stride + stride / 2;
                int columns = Math.min(PixelTile.SIZE - column, (PixelTile.SIZE - sourceX % PixelTile.SIZE + stride - 1) / stride);
                var tile = source.tile(sourceX / PixelTile.SIZE, sourceY / PixelTile.SIZE);
                if (tile != null) {
                    int[] cells = tile.decode();
                    int localX = sourceX % PixelTile.SIZE, localY = sourceY % PixelTile.SIZE;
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
