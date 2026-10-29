package net.methanium.veiled.map.cartography;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** Bounded, deduplicated square-tip stroke with clipping before rasterization. */
public final class PixelStroke {
    private final int width, height, diameter, color;
    private final BitSet cells = new BitSet();
    private int count;
    private List<PixelSpan> cached;
    public PixelStroke(int width, int height, int diameter, int color) {
        if (width < 1 || height < 1 || width > CartographyLimits.PAGE_DIMENSION || height > CartographyLimits.PAGE_DIMENSION
                || diameter < 1 || diameter > 16) throw new IllegalArgumentException("Invalid brush dimensions");
        this.width = width; this.height = height; this.diameter = diameter; this.color = color;
    }
    public int size() { return count; }
    public void segment(MapPoint a, MapPoint b) {
        double dx = b.x() - a.x(), dy = b.y() - a.y(), enter = 0, exit = 1;
        if (!Double.isFinite(a.x()) || !Double.isFinite(a.y()) || !Double.isFinite(dx) || !Double.isFinite(dy)) return;
        int radius = diameter / 2;
        double[] p = {-dx, dx, -dy, dy};
        double[] q = {a.x() + radius, width + radius - 0.000001 - a.x(), a.y() + radius, height + radius - 0.000001 - a.y()};
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) { if (q[i] < 0) return; }
            else if (p[i] < 0) enter = Math.max(enter, q[i] / p[i]);
            else exit = Math.min(exit, q[i] / p[i]);
        }
        if (enter > exit) return;
        int x = (int) Math.floor(a.x() + enter * dx), y = (int) Math.floor(a.y() + enter * dy);
        int endX = (int) Math.floor(a.x() + exit * dx), endY = (int) Math.floor(a.y() + exit * dy);
        int stepX = x < endX ? 1 : -1, stepY = y < endY ? 1 : -1;
        int distanceX = Math.abs(endX - x), distanceY = -Math.abs(endY - y), error = distanceX + distanceY;
        while (true) {
            for (int row = Math.max(0, y - radius); row < Math.min(height, y - radius + diameter); row++)
                for (int column = Math.max(0, x - radius); column < Math.min(width, x - radius + diameter); column++) {
                    int key = row * width + column;
                    if (!cells.get(key)) {
                        if (count >= CartographyLimits.PIXEL_SPANS) throw new IllegalArgumentException("World brush reached its pixel budget. Finish or discard the trace.");
                        cells.set(key); count++; cached = null;
                    }
                }
            if (x == endX && y == endY) break;
            int twice = error * 2;
            if (twice >= distanceY) { error += distanceY; x += stepX; }
            if (twice <= distanceX) { error += distanceX; y += stepY; }
        }
    }
    public List<PixelSpan> spans(int limit) {
        if (cached != null) return cached.size() <= limit ? cached : cached.subList(0, limit);
        var result = new ArrayList<PixelSpan>();
        for (int cell = cells.nextSetBit(0); cell >= 0 && result.size() < limit;) {
            int end = Math.min(cells.nextClearBit(cell), (cell / width + 1) * width);
            result.add(new PixelSpan(cell % width, cell / width, end - cell, color));
            cell = cells.nextSetBit(end);
        }
        var spans = List.copyOf(result);
        if (limit >= CartographyLimits.PIXEL_SPANS) cached = spans;
        return spans;
    }
}
