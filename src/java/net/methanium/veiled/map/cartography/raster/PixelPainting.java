package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.validation.*;

import java.util.*;

/** Integer geometry shared by gesture previews and committed patches. */
public final class PixelPainting {
    private PixelPainting() {}

    @FunctionalInterface
    public interface CellConsumer { void accept(int x, int y); }

    public static void visitLine(int x, int y, int endX, int endY, CellConsumer consumer) {
        int dx = Math.abs(endX - x), sx = x < endX ? 1 : -1;
        int dy = -Math.abs(endY - y), sy = y < endY ? 1 : -1, error = dx + dy;
        while (true) {
            consumer.accept(x, y);
            if (x == endX && y == endY) return;
            int twice = 2 * error;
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

    /** Scanline flood fill with a bounded visited bitmap, including transparent cells. */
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
        var encoded = new HashMap<Integer, PixelTile>();
        layer.tiles().forEach(tile -> encoded.put(tile.tileY() * 256 + tile.tileX(), tile));
        var tiles = new HashMap<Integer, int[]>();
        int[] remaining = {processingBudget};
        java.util.function.IntBinaryOperator sample = (column, row) -> {
            if (--remaining[0] < 0) throw new IllegalArgumentException("Fill processing budget exceeded");
            if ((remaining[0] & 1023) == 0 && (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()))
                throw new java.util.concurrent.CancellationException();
            int key = row / 32 * 256 + column / 32;
            int[] tile = tiles.computeIfAbsent(key, ignored -> encoded.containsKey(key) ? encoded.get(key).decode() : null);
            return tile == null ? 0 : tile[row % 32 * 32 + column % 32];
        };
        int original = sample.applyAsInt(x, y);
        if (skipNoop && original == color) return List.of();
        var visited = new BitSet(width * height);
        var pending = new ArrayDeque<Integer>(); pending.add(y * width + x);
        var result = new ArrayList<PixelSpan>();
        while (!pending.isEmpty()) {
            if (cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            int cell = pending.removeLast(), row = cell / width, column = cell % width;
            if (visited.get(cell) || sample.applyAsInt(column, row) != original) continue;
            int left = column, right = column;
            while (left > 0 && !visited.get(row * width + left - 1) && sample.applyAsInt(left - 1, row) == original) left--;
            while (right + 1 < width && !visited.get(row * width + right + 1) && sample.applyAsInt(right + 1, row) == original) right++;
            visited.set(row * width + left, row * width + right + 1);
            result.add(new PixelSpan(left, row, right - left + 1, color));
            if (result.size() > CartographyLimits.PIXEL_SPANS) throw new IllegalArgumentException("Fill is too complex");
            for (int neighbor : new int[] {row - 1, row + 1}) {
                if (neighbor < 0 || neighbor >= height) continue;
                boolean run = false;
                for (int next = left; next <= right; next++) {
                    boolean matches = !visited.get(neighbor * width + next) && sample.applyAsInt(next, neighbor) == original;
                    if (matches && !run) pending.add(neighbor * width + next);
                    run = matches;
                }
            }
        }
        return List.copyOf(result);
    }
}
