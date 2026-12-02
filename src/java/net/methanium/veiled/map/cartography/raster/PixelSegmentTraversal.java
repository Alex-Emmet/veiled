package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.map.cartography.model.MapPoint;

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
        double[] p = {-dx, dx, -dy, dy};
        double[] q = {
            a.x() + radius, width + radius - 0.000001 - a.x(),
            a.y() + radius, height + radius - 0.000001 - a.y()
        };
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
        int x = (int) Math.floor(a.x() + enter * dx);
        int y = (int) Math.floor(a.y() + enter * dy);
        int endX = (int) Math.floor(a.x() + exit * dx);
        int endY = (int) Math.floor(a.y() + exit * dy);
        int stepX = x < endX ? 1 : -1;
        int stepY = y < endY ? 1 : -1;
        int distanceX = Math.abs(endX - x);
        int distanceY = -Math.abs(endY - y);
        int error = distanceX + distanceY;
        double length = dx * dx + dy * dy;
        while (true) {
            double centerX = x + 0.5, centerY = y + 0.5;
            double t = length == 0 ? 0
                : Math.clamp(((centerX - a.x()) * dx
                    + (centerY - a.y()) * dy) / length, 0, 1);
            for (int row = Math.max(0, y - radius);
                    row < Math.min(height, y - radius + diameter); row++) {
                for (int column = Math.max(0, x - radius);
                        column < Math.min(width, x - radius + diameter); column++) {
                    visitor.visit(column, row, t);
                }
            }
            if (x == endX && y == endY) break;
            int twice = error * 2;
            if (twice >= distanceY) { error += distanceY; x += stepX; }
            if (twice <= distanceX) { error += distanceX; y += stepY; }
        }
    }
}
