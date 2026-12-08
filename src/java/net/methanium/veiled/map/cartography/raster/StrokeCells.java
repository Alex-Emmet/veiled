package net.methanium.veiled.map.cartography.raster;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class StrokeCells {
    @FunctionalInterface
    interface ColorResolver {
        Integer color(int x, int y, double alongSegment);
    }

    private final PixelSegmentTraversal.Tip tip;
    private final TreeMap<Integer, TreeMap<Integer, Integer>> rows = new TreeMap<>();
    private int size;
    private List<PixelSpan> cached;

    StrokeCells(int width, int height, int diameter) {
        tip = new PixelSegmentTraversal.Tip(width, height, diameter);
    }

    int size() { return size; }

    PixelSegmentTraversal.Cursor begin(MapPoint a, MapPoint b) {
        return PixelSegmentTraversal.begin(tip, a, b);
    }

    boolean advance(PixelSegmentTraversal.Cursor cursor, BooleanSupplier tryWork, ColorResolver resolver, String budgetMessage) {
        return cursor == null || cursor.advance(tryWork, (x, y, along) -> {
            var row = rows.get(y);
            if (row != null && row.containsKey(x)) return true;
            if (size >= CartographyLimits.PIXEL_SPANS) throw new IllegalArgumentException(budgetMessage);
            Integer color = resolver.color(x, y, along);
            if (color == null) return false;
            if (rows.computeIfAbsent(y, ignored -> new TreeMap<>()).put(x, color) == null) size++;
            cached = null;
            return true;
        });
    }

    List<PixelSpan> spans(int limit) {
        return spans(limit, () -> {});
    }

    List<PixelSpan> spans(int limit, Runnable checkpoint) {
        if (limit <= 0) return List.of();
        if (cached != null) return cached.size() <= limit ? cached : cached.subList(0, limit);
        var result = new ArrayList<PixelSpan>();
        for (var row : rows.entrySet()) {
            if (result.size() >= limit) break;
            int start = -1, end = -1, color = 0;
            for (var cell : row.getValue().entrySet()) {
                checkpoint.run();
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
