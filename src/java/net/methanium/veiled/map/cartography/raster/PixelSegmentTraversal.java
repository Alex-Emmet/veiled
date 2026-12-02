package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class PixelSegmentTraversal {
    @FunctionalInterface
    interface CellVisitor {
        void visit(int x, int y, double alongSegment);
    }

    private PixelSegmentTraversal() {}

    static void visit(int width, int height, int diameter,
                      MapPoint a, MapPoint b, CellVisitor visitor) {
        double dx = b.x() - a.x(), dy = b.y() - a.y();
        double enter = 0, exit = 1;
        if (!Double.isFinite(a.x()) || !Double.isFinite(a.y())
                || !Double.isFinite(dx) || !Double.isFinite(dy)) return;
        int radius = diameter / 2;
        double right = (long) width + radius - 0.000001;
        double bottom = (long) height + radius - 0.000001;
        double[] p = {-dx, dx, -dy, dy};
        double[] q = {a.x() + radius, right - a.x(), a.y() + radius, bottom - a.y()};
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) {
                if (q[i] < 0) return;
            } else if (p[i] < 0) {
                enter = Math.max(enter, q[i] / p[i]);
            } else {
                exit = Math.min(exit, q[i] / p[i]);
            }
        }
        if (enter > exit) return;
        long x = clippedCell(a.x(), dx, enter, radius, right);
        long y = clippedCell(a.y(), dy, enter, radius, bottom);
        long endX = clippedCell(a.x(), dx, exit, radius, right);
        long endY = clippedCell(a.y(), dy, exit, radius, bottom);
        int stepX = x < endX ? 1 : -1;
        int stepY = y < endY ? 1 : -1;
        long distanceX = Math.abs(endX - x);
        long distanceY = -Math.abs(endY - y);
        if (Math.max(distanceX, -distanceY) >= CartographyLimits.PIXEL_SPANS)
            throw new IllegalArgumentException("Brush segment exceeds the pixel budget");
        long error = distanceX + distanceY;
        double scale = Double.isFinite(dx * dx + dy * dy) ? 1 : Math.max(Math.abs(dx), Math.abs(dy));
        double directionX = dx / scale, directionY = dy / scale;
        double length = directionX * directionX + directionY * directionY;
        while (true) {
            double centerX = x + 0.5, centerY = y + 0.5;
            double t = length == 0 ? 0
                : Math.clamp(((centerX - a.x()) / scale * directionX
                    + (centerY - a.y()) / scale * directionY) / length, 0, 1);
            for (int row = Math.toIntExact(Math.max(0, y - radius));
                    row < Math.min(height, y - radius + diameter); row++) {
                for (int column = Math.toIntExact(Math.max(0, x - radius));
                        column < Math.min(width, x - radius + diameter); column++) {
                    visitor.visit(column, row, t);
                }
            }
            if (x == endX && y == endY) break;
            long twice = error * 2;
            if (twice >= distanceY) { error += distanceY; x += stepX; }
            if (twice <= distanceX) { error += distanceX; y += stepY; }
        }
    }

    private static long clippedCell(double origin, double direction, double fraction, int radius, double end) {
        return (long) Math.floor(Math.clamp(origin + fraction * direction, -radius, end));
    }
}
