package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.validation.*;

/** A horizontal run of cells. Color zero erases cells. */
public record PixelSpan(int x, int y, int length, int color) {
    public PixelSpan {
        if (x < 0 || y < 0 || length < 1 || x > CartographyLimits.PAGE_DIMENSION - length
                || y >= CartographyLimits.PAGE_DIMENSION || color != 0 && color >>> 24 != 255)
            throw new IllegalArgumentException("Invalid pixel span");
    }
}
