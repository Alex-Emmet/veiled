package net.methanium.veiled.map.cartography.raster;

import java.util.List;
import net.methanium.veiled.map.cartography.model.MapPoint;

/** Bounded square-tip rasterizer that resolves color once for each newly selected cell. */
public final class ColoredPixelStroke {
    @FunctionalInterface public interface CellColorResolver { int color(int x, int y, double alongSegment); }
    private final StrokeCells cells;

    public ColoredPixelStroke(int width, int height, int diameter) {
        cells = new StrokeCells(width, height, diameter);
    }

    public int size() { return cells.size(); }

    public void segment(MapPoint a, MapPoint b, CellColorResolver resolver) {
        cells.segment(a, b, (x, y, along) -> {
            int color = resolver.color(x, y, along);
            if ((color >>> 24) != 0xFF)
                throw new IllegalArgumentException("World brush colors must be opaque");
            return color;
        }, "World brush pixel budget exceeded");
    }

    public List<PixelSpan> spans(int limit) { return cells.spans(limit); }
}
