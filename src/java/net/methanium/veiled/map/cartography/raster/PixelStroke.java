package net.methanium.veiled.map.cartography.raster;

import java.util.List;
import net.methanium.veiled.map.cartography.model.MapPoint;

/** Bounded, deduplicated square-tip stroke with clipping before rasterization. */
public final class PixelStroke {
    private final int color;
    private final StrokeCells cells;

    public PixelStroke(int width, int height, int diameter, int color) {
        cells = new StrokeCells(width, height, diameter);
        this.color = color;
    }
    public int size() { return cells.size(); }

    public void segment(MapPoint a, MapPoint b) {
        cells.advance(cells.begin(a, b), () -> true, (x, y, along) -> color,
            "World brush reached its pixel budget. Finish or discard the trace.");
    }

    public List<PixelSpan> spans(int limit) { return cells.spans(limit); }
}
