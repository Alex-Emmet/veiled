package net.methanium.veiled.map.cartography.raster;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class StrokeCells {
    @FunctionalInterface
    interface ColorResolver {
        int color(int x, int y, double alongSegment);
    }

    private final int width, height, diameter;
    private final TreeMap<Integer, TreeMap<Integer, Integer>> rows = new TreeMap<>();
    private int size;
    private List<PixelSpan> cached;

    StrokeCells(int width, int height, int diameter) {
        if (width < 1 || height < 1 || width > CartographyLimits.PAGE_DIMENSION || height > CartographyLimits.PAGE_DIMENSION
                || diameter < 1 || diameter > 16) throw new IllegalArgumentException("Invalid brush dimensions");
        this.width = width;
        this.height = height;
        this.diameter = diameter;
    }

    int size() { return size; }

    void segment(MapPoint a, MapPoint b, ColorResolver resolver, String budgetMessage) {
        PixelSegmentTraversal.visit(width, height, diameter, a, b, (x, y, along) -> {
            var row = rows.get(y);
            if (row != null && row.containsKey(x)) return;
            if (size >= CartographyLimits.PIXEL_SPANS) throw new IllegalArgumentException(budgetMessage);
            int color = resolver.color(x, y, along);
            if (rows.computeIfAbsent(y, ignored -> new TreeMap<>()).put(x, color) == null) size++;
            cached = null;
        });
    }

    List<PixelSpan> spans(int limit) {
        if (limit <= 0) return List.of();
        if (cached != null) return cached.size() <= limit ? cached : cached.subList(0, limit);
        var result = new ArrayList<PixelSpan>();
        for (var row : rows.entrySet()) {
            if (result.size() >= limit) break;
            int start = -1, end = -1, color = 0;
            for (var cell : row.getValue().entrySet()) {
                int x = cell.getKey();
                if (start >= 0 && (x != end || cell.getValue() != color)) {
                    result.add(new PixelSpan(start, row.getKey(), end - start, color));
                    if (result.size() == limit) return List.copyOf(result);
                    start = -1;
                }
                if (start < 0) {
                    start = x;
                    color = cell.getValue();
                }
                end = Math.incrementExact(x);
            }
            result.add(new PixelSpan(start, row.getKey(), end - start, color));
        }
        var spans = List.copyOf(result);
        if (limit >= CartographyLimits.PIXEL_SPANS) cached = spans;
        return spans;
    }
}
