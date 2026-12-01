package net.methanium.veiled.map.cartography.raster;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

/** Integer geometry shared by gesture previews and committed patches. */
public final class PixelPainting {
    private PixelPainting() {}

    @FunctionalInterface
    public interface CellConsumer { void accept(int x, int y); }

    public static void visitLine(int x, int y, int endX, int endY, CellConsumer consumer) {
        long dx = Math.abs((long) endX - x), dy = -Math.abs((long) endY - y);
        if (Math.max(dx, -dy) >= CartographyLimits.PIXEL_SPANS)
            throw new IllegalArgumentException("Line exceeds the pixel span budget");
        long error = dx + dy;
        int sx = x < endX ? 1 : -1, sy = y < endY ? 1 : -1;
        while (true) {
            consumer.accept(x, y);
            if (x == endX && y == endY) return;
            long twice = 2 * error;
            if (twice >= dy) { error += dy; x += sx; }
            if (twice <= dx) { error += dx; y += sy; }
        }
    }

    public static List<PixelSpan> line(int x, int y, int endX, int endY, int color) {
        var spans = new ArrayList<PixelSpan>();
        visitLine(x, y, endX, endY, (cellX, cellY) -> spans.add(new PixelSpan(cellX, cellY, 1, color)));
        return List.copyOf(spans);
    }

    public static List<PixelSpan> rectangle(int x, int y, int endX, int endY, int color, boolean filled) {
        int left = Math.min(x, endX), right = Math.max(x, endX), top = Math.min(y, endY), bottom = Math.max(y, endY);
        if (left < 0 || top < 0 || right >= CartographyLimits.PAGE_DIMENSION || bottom >= CartographyLimits.PAGE_DIMENSION)
            throw new IllegalArgumentException("Invalid rectangle dimensions");
        long height = (long) bottom - top + 1;
        long count = height + (!filled && right > left ? Math.max(0, height - 2) : 0);
        if (count > CartographyLimits.PIXEL_SPANS)
            throw new IllegalArgumentException("Rectangle exceeds the pixel span budget");

        var spans = new ArrayList<PixelSpan>();
        for (int row = top; row <= bottom; row++) {
            if (filled || row == top || row == bottom) spans.add(new PixelSpan(left, row, right - left + 1, color));
            else {
                spans.add(new PixelSpan(left, row, 1, color));
                if (right != left) spans.add(new PixelSpan(right, row, 1, color));
            }
        }
        return List.copyOf(spans);
    }

    /** Scanline flood fill with visited spans indexed by row. */
    public static List<PixelSpan> fill(PixelLayer layer, int width, int height, int x, int y, int color) {
        return fill(layer, width, height, x, y, color, 32_000_000, () -> false);
    }

    public static List<PixelSpan> fill(PixelLayer layer, int width, int height, int x, int y, int color,
            int processingBudget, java.util.function.BooleanSupplier cancelled) {
        return fill(layer, width, height, x, y, color, processingBudget, cancelled, true);
    }

    public static List<PixelSpan> fillSelection(PixelLayer layer, int width, int height, int x, int y,
            int processingBudget, java.util.function.BooleanSupplier cancelled) {
        return fill(layer, width, height, x, y, 0xFFFFFFFF, processingBudget, cancelled, false);
    }

    private static List<PixelSpan> fill(PixelLayer layer, int width, int height, int x, int y, int color,
            int processingBudget, java.util.function.BooleanSupplier cancelled, boolean skipNoop) {
        if (x < 0 || y < 0 || x >= width || y >= height) return List.of();
        if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
        var tiles = new PixelSampler(layer);
        int[] remaining = {processingBudget};
        java.util.function.IntBinaryOperator sample = (column, row) -> {
            if (--remaining[0] < 0) throw new IllegalArgumentException("Fill processing budget exceeded");
            if ((remaining[0] & 1023) == 0 && (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()))
                throw new java.util.concurrent.CancellationException();
            return tiles.sample(column, row);
        };
        int original = sample.applyAsInt(x, y);
        if (skipNoop && original == color) return List.of();
        var visited = new HashMap<Integer, NavigableMap<Integer, Integer>>();
        record Cell(int x, int y) {}
        var pending = new ArrayDeque<Cell>();
        pending.push(new Cell(x, y));
        var result = new ArrayList<PixelSpan>();
        while (!pending.isEmpty()) {
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            var cell = pending.pop();
            int row = cell.y(), column = cell.x();
            var rowVisits = visited.get(row);
            if (visited(rowVisits, column) || sample.applyAsInt(column, row) != original) continue;
            int left = column, right = column;
            while (left > 0 && !visited(rowVisits, left - 1) && sample.applyAsInt(left - 1, row) == original) left--;
            while (right + 1 < width && !visited(rowVisits, right + 1) && sample.applyAsInt(right + 1, row) == original) right++;
            visited.computeIfAbsent(row, ignored -> new TreeMap<>()).put(left, right);
            result.add(new PixelSpan(left, row, right - left + 1, color));
            if (result.size() > CartographyLimits.PIXEL_SPANS) throw new IllegalArgumentException("Fill is too complex");
            for (int neighbor : new int[] {row - 1, row + 1}) {
                if (neighbor < 0 || neighbor >= height) continue;
                var neighborVisits = visited.get(neighbor);
                boolean run = false;
                for (int next = left; next <= right; next++) {
                    boolean matches = !visited(neighborVisits, next) && sample.applyAsInt(next, neighbor) == original;
                    if (matches && !run) {
                        if (pending.size() >= CartographyLimits.PIXEL_SPANS)
                            throw new IllegalArgumentException("Fill is too complex");
                        pending.push(new Cell(next, neighbor));
                    }
                    run = matches;
                }
            }
        }
        return List.copyOf(result);
    }

    private static boolean visited(NavigableMap<Integer, Integer> spans, int x) {
        var span = spans == null ? null : spans.floorEntry(x);
        return span != null && x <= span.getValue();
    }
}
