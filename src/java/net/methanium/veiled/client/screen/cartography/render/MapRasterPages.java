package net.methanium.veiled.client.screen.cartography.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

public final class MapRasterPages {
    static final int MAX_VISIBLE_PAGES = 2048;

    record Coordinate(int x, int y, int detail) {
        int side() { return PixelTile.SIZE << detail; }
    }

    public record Window(int left, int top, int right, int bottom, int centerX, int centerY, int detail) {
        long size() { return (long) Math.max(0, right - left) * Math.max(0, bottom - top); }

        List<Coordinate> nearestFirst() {
            var coordinates = new ArrayList<Coordinate>(Math.toIntExact(size()));
            for (int y = top; y < bottom; y++) {
                for (int x = left; x < right; x++) coordinates.add(new Coordinate(x, y, detail));
            }
            coordinates.sort(Comparator.comparingLong(coordinate -> {
                long dx = coordinate.x() - centerX, dy = coordinate.y() - centerY;
                return dx * dx + dy * dy;
            }));
            return List.copyOf(coordinates);
        }

        public List<RasterPageAddress> positions() {
            return nearestFirst().stream().map(point -> new RasterPageAddress(point.x(), point.y(), point.detail())).toList();
        }
    }

    private MapRasterPages() {}

    public static Window window(MapPoint top, MapPoint bottom, double zoom) {
        for (int detail = 0; ; detail++) {
            int side = PixelTile.SIZE << detail;
            int end = Math.ceilDiv(CartographyLimits.PAGE_DIMENSION, side);
            int left = Math.clamp((int) Math.floor(top.x() / side), 0, end);
            int upper = Math.clamp((int) Math.floor(top.y() / side), 0, end);
            int right = Math.clamp((int) Math.ceil(bottom.x() / side), 0, end);
            int lower = Math.clamp((int) Math.ceil(bottom.y() / side), 0, end);
            int centerX = Math.clamp((int) Math.floor((top.x() + bottom.x()) / (2.0 * side)), left, Math.max(left, right - 1));
            int centerY = Math.clamp((int) Math.floor((top.y() + bottom.y()) / (2.0 * side)), upper, Math.max(upper, lower - 1));
            var window = new Window(left, upper, right, lower, centerX, centerY, detail);
            if ((zoom * (1 << detail) >= 0.5 && window.size() <= MAX_VISIBLE_PAGES)
                    || detail == RasterPageAddress.MAX_DETAIL) return window;
        }
    }

    static PixelTile read(PixelLayer source, Coordinate coordinate) {
        return new RasterPageAddress(coordinate.x(), coordinate.y(), coordinate.detail()).read(source);
    }
}
