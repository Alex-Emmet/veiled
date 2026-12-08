package net.methanium.veiled.map.cartography.raster;

import java.util.function.BooleanSupplier;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class PixelSegmentTraversal {
    @FunctionalInterface
    interface CellVisitor {
        boolean visit(int x, int y, double alongSegment);
    }

    record Tip(int width, int height, int diameter) {
        Tip {
            if (width < 1 || height < 1 || width > CartographyLimits.PAGE_DIMENSION || height > CartographyLimits.PAGE_DIMENSION
                    || diameter < 1 || diameter > 16) throw new IllegalArgumentException("Invalid brush dimensions");
        }
    }

    private PixelSegmentTraversal() {}

    static Cursor begin(Tip tip, MapPoint a, MapPoint b) {
        double dx = b.x() - a.x(), dy = b.y() - a.y();
        double enter = 0, exit = 1;
        if (!Double.isFinite(a.x()) || !Double.isFinite(a.y())
                || !Double.isFinite(dx) || !Double.isFinite(dy)) return null;
        int radius = tip.diameter() / 2;
        double right = (long) tip.width() + radius - 0.000001;
        double bottom = (long) tip.height() + radius - 0.000001;
        double[] p = {-dx, dx, -dy, dy};
        double[] q = {a.x() + radius, right - a.x(), a.y() + radius, bottom - a.y()};
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) {
                if (q[i] < 0) return null;
            } else if (p[i] < 0) {
                enter = Math.max(enter, q[i] / p[i]);
            } else {
                exit = Math.min(exit, q[i] / p[i]);
            }
        }
        if (enter > exit) return null;
        long x = clippedCell(a.x(), dx, enter, radius, right);
        long y = clippedCell(a.y(), dy, enter, radius, bottom);
        long endX = clippedCell(a.x(), dx, exit, radius, right);
        long endY = clippedCell(a.y(), dy, exit, radius, bottom);
        return new Cursor(tip, a, dx, dy, x, y, endX, endY);
    }

    static final class Cursor {
        private final Tip tip;
        private final int radius;
        private final long endX, endY, distanceX, distanceY;
        private final int stepX, stepY;
        private final MapPoint origin;
        private final double scale, directionX, directionY, length;
        private long x, y, error;
        private int left, right, bottom, column, row;
        private double along;
        private boolean centerAdmitted, cellAdmitted, complete;

        private Cursor(Tip tip, MapPoint origin, double dx, double dy,
                long x, long y, long endX, long endY) {
            this.tip = tip;
            radius = tip.diameter() / 2;
            this.origin = origin;
            this.x = x;
            this.y = y;
            this.endX = endX;
            this.endY = endY;
            stepX = x < endX ? 1 : -1;
            stepY = y < endY ? 1 : -1;
            distanceX = Math.abs(endX - x);
            distanceY = -Math.abs(endY - y);
            if (Math.max(distanceX, -distanceY) >= CartographyLimits.PIXEL_SPANS)
                throw new IllegalArgumentException("Brush segment exceeds the pixel budget");
            error = distanceX + distanceY;
            scale = Double.isFinite(dx * dx + dy * dy) ? 1 : Math.max(Math.abs(dx), Math.abs(dy));
            directionX = dx / scale;
            directionY = dy / scale;
            length = directionX * directionX + directionY * directionY;
        }

        boolean advance(BooleanSupplier tryWork, CellVisitor visitor) {
            while (!complete) {
                if (!centerAdmitted) {
                    if (!tryWork.getAsBoolean()) return false;
                    beginCenter();
                }
                while (left < right && row < bottom) {
                    if (!cellAdmitted && !tryWork.getAsBoolean()) return false;
                    cellAdmitted = true;
                    if (!visitor.visit(column, row, along)) return false;
                    cellAdmitted = false;
                    if (++column == right) {
                        column = left;
                        row++;
                    }
                }
                moveCenter();
            }
            return true;
        }

        private void beginCenter() {
            centerAdmitted = true;
            along = length == 0 ? 0
                : Math.clamp(((x + 0.5 - origin.x()) / scale * directionX
                    + (y + 0.5 - origin.y()) / scale * directionY) / length, 0, 1);
            column = left = Math.toIntExact(Math.max(0, x - radius));
            right = Math.toIntExact(Math.min(tip.width(), x - radius + tip.diameter()));
            row = Math.toIntExact(Math.max(0, y - radius));
            bottom = Math.toIntExact(Math.min(tip.height(), y - radius + tip.diameter()));
        }

        private void moveCenter() {
            if (x == endX && y == endY) {
                complete = true;
                return;
            }
            long twice = error * 2;
            if (twice >= distanceY) { error += distanceY; x += stepX; }
            if (twice <= distanceX) { error += distanceX; y += stepY; }
            centerAdmitted = false;
        }
    }

    private static long clippedCell(double origin, double direction, double fraction, int radius, double end) {
        return (long) Math.floor(Math.clamp(origin + fraction * direction, -radius, end));
    }
}
