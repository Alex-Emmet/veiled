package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import java.util.*;

import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelSpan;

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
        PixelSegmentTraversal.visit(width, height, diameter, a, b, (x, y, along) -> {
            int key = y * width + x;
            if (cells.containsKey(key)) return;
            if (cells.size() >= CartographyLimits.PIXEL_SPANS)
                throw new IllegalArgumentException("World brush pixel budget exceeded");
            int color = resolver.color(x, y, along);
            if ((color >>> 24) != 0xFF)
                throw new IllegalArgumentException("World brush colors must be opaque");
            cells.put(key, color);
        });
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
