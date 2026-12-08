package net.methanium.veiled.map.cartography.raster;

import java.util.List;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.map.cartography.model.MapPoint;

/** Bounded square-tip rasterizer that resolves color once for each newly selected cell. */
public final class ColoredPixelStroke {
    @FunctionalInterface public interface CellColorResolver { int color(int x, int y, double alongSegment); }
    @FunctionalInterface public interface IncrementalColorResolver { Integer color(int x, int y, double alongSegment); }
    private final StrokeCells cells;

    public ColoredPixelStroke(int width, int height, int diameter) {
        cells = new StrokeCells(width, height, diameter);
    }

    public int size() { return cells.size(); }

    public void segment(MapPoint a, MapPoint b, CellColorResolver resolver) {
        begin(a, b).advance(() -> true, resolver::color);
    }

    public Segment begin(MapPoint a, MapPoint b) { return new Segment(cells.begin(a, b)); }

    public final class Segment {
        private final PixelSegmentTraversal.Cursor cursor;

        private Segment(PixelSegmentTraversal.Cursor cursor) { this.cursor = cursor; }

        public boolean advance(BooleanSupplier tryWork, IncrementalColorResolver resolver) {
            return cells.advance(cursor, tryWork, (x, y, along) -> {
                Integer color = resolver.color(x, y, along);
                if (color != null && color >>> 24 != 0xFF)
                    throw new IllegalArgumentException("World brush colors must be opaque");
                return color;
            }, "World brush pixel budget exceeded");
        }
    }

    public List<PixelSpan> spans(int limit) { return cells.spans(limit); }

    public List<PixelSpan> spans(int limit, Runnable checkpoint) { return cells.spans(limit, checkpoint); }
}
