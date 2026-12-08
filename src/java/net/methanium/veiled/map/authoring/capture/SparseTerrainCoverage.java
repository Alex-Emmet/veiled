package net.methanium.veiled.map.authoring.capture;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

public final class SparseTerrainCoverage {
    private SparseTerrainCoverage() {}

    public static final class BudgetExceeded extends IllegalArgumentException {
        public BudgetExceeded() { super("Terrain coverage budget exceeded"); }
    }

    public record Run(int y, int fromX, int toXExclusive) {}

    public record Coverage(List<Run> runs, long distinctCells) {
        public Coverage { runs = List.copyOf(runs); }
    }

    public static Coverage normalize(int width, int height, List<PixelSpan> coverage) {
        if (width < 1 || height < 1 || width > CartographyLimits.PAGE_DIMENSION
                || height > CartographyLimits.PAGE_DIMENSION)
            throw new IllegalArgumentException("Invalid terrain page dimensions");
        if (coverage.size() > CartographyLimits.PIXEL_SPANS) throw new BudgetExceeded();

        long submittedCells = 0;
        for (var span : coverage) {
            long end = (long) span.x() + span.length();
            if (span.color() != 0xFFFFFFFF || span.y() >= height || end > width)
                throw new IllegalArgumentException("Invalid terrain coverage mask");
            submittedCells += span.length();
            if (submittedCells > CartographyLimits.TERRAIN_CELLS_PER_ACTION) throw new BudgetExceeded();
        }

        var sorted = coverage.stream()
            .sorted(Comparator.comparingInt(PixelSpan::y).thenComparingInt(PixelSpan::x))
            .toList();
        var runs = new ArrayList<Run>();
        Run pending = null;
        long distinct = 0;
        for (var span : sorted) {
            int end = Math.toIntExact((long) span.x() + span.length());
            if (pending != null && pending.y() == span.y() && span.x() <= pending.toXExclusive()) {
                int mergedEnd = Math.max(end, pending.toXExclusive());
                distinct += (long) mergedEnd - pending.toXExclusive();
                pending = new Run(pending.y(), pending.fromX(), mergedEnd);
            } else {
                if (pending != null) runs.add(pending);
                pending = new Run(span.y(), span.x(), end);
                distinct += span.length();
            }
        }
        if (pending != null) runs.add(pending);
        return new Coverage(runs, distinct);
    }
}
