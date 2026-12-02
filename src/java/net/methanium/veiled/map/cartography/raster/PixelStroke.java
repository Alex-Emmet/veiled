package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelSpan;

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
        PixelSegmentTraversal.visit(width, height, diameter, a, b, (x, y, along) -> {
            int key = y * width + x;
            if (cells.get(key)) return;
            if (count >= CartographyLimits.PIXEL_SPANS)
                throw new IllegalArgumentException(
                    "World brush reached its pixel budget. Finish or discard the trace.");
            cells.set(key);
            count++;
            cached = null;
        });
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
