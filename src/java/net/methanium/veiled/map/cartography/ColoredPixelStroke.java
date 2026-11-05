package net.methanium.veiled.map.cartography;

import java.util.*;

/** Bounded square-tip rasterizer that resolves color once for each newly selected cell. */
public final class ColoredPixelStroke {
    @FunctionalInterface public interface CellColorResolver { int color(int x, int y, double alongSegment); }
    private final int width, height, diameter;
    private final Map<Integer, Integer> cells = new HashMap<>();

    public ColoredPixelStroke(int width, int height, int diameter) {
        if (width < 1 || height < 1 || width > CartographyLimits.PAGE_DIMENSION || height > CartographyLimits.PAGE_DIMENSION
                || diameter < 1 || diameter > 16) throw new IllegalArgumentException("Invalid brush dimensions");
        this.width = width; this.height = height; this.diameter = diameter;
    }
    public int size() { return cells.size(); }

    public void segment(MapPoint a, MapPoint b, CellColorResolver resolver) {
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
            double centerX = x + 0.5, centerY = y + 0.5;
            double length = dx * dx + dy * dy;
            double t = length == 0 ? 0 : Math.clamp(((centerX - a.x()) * dx + (centerY - a.y()) * dy) / length, 0, 1);
            for (int row = Math.max(0, y - radius); row < Math.min(height, y - radius + diameter); row++)
                for (int column = Math.max(0, x - radius); column < Math.min(width, x - radius + diameter); column++) {
                    int key = row * width + column;
                    if (cells.containsKey(key)) continue;
                    if (cells.size() >= CartographyLimits.PIXEL_SPANS) throw new IllegalArgumentException("World brush pixel budget exceeded");
                    int color = resolver.color(column, row, t);
                    if ((color >>> 24) != 0xFF) throw new IllegalArgumentException("World brush colors must be opaque");
                    cells.put(key, color);
                }
            if (x == endX && y == endY) break;
            int twice = error * 2;
            if (twice >= distanceY) { error += distanceY; x += stepX; }
            if (twice <= distanceX) { error += distanceX; y += stepY; }
        }
    }

    public List<PixelSpan> spans(int limit) {
        var keys = new ArrayList<>(cells.keySet());
        Collections.sort(keys);
        var result = new ArrayList<PixelSpan>();
        for (int i = 0; i < keys.size() && result.size() < limit;) {
            int first = keys.get(i), y = first / width, x = first % width, color = cells.get(first), end = x + 1;
            i++;
            while (i < keys.size()) {
                int next = keys.get(i);
                if (next / width != y || next % width != end || cells.get(next) != color) break;
                end++; i++;
            }
            result.add(new PixelSpan(x, y, end - x, color));
        }
        return List.copyOf(result);
    }
}
