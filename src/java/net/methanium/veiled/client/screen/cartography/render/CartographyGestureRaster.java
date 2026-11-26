package net.methanium.veiled.client.screen.cartography.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.methanium.veiled.client.screen.cartography.render.MapRasterPages.Window;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;

public final class CartographyGestureRaster {
    private record Patch(int start, int end, int color) {}
    private record Preview(PixelTile source, PixelTile tile) {}

    private List<PixelSpan> gesture = List.of();
    private Window window;
    private Map<RasterPageAddress, List<Patch>> patches = Map.of();
    private final Map<RasterPageAddress, Preview> previews = new HashMap<>();

    public void use(List<PixelSpan> spans, Window visible) {
        if (gesture.equals(spans) && Objects.equals(window, visible)) return;
        gesture = spans;
        window = visible;
        patches = visible == null || spans.isEmpty() ? Map.of() : group(spans, visible);
        previews.clear();
    }

    public PixelTile tile(RasterPageAddress address, PixelTile source) {

        var edits = patches.get(address);
        if (edits == null) return source;
        var preview = previews.get(address);
        if (preview != null && preview.source() == source) return preview.tile();

        int[] colors = source == null ? new int[PixelTile.CELLS] : source.decode();
        for (var edit : edits) Arrays.fill(colors, edit.start(), edit.end(), edit.color());
        PixelTile tile = Arrays.stream(colors).anyMatch(color -> color != 0) ? PixelTile.encode(address.x(), address.y(), colors) : null;
        previews.put(address, new Preview(source, tile));
        return tile;
    }

    private static Map<RasterPageAddress, List<Patch>> group(List<PixelSpan> gesture, Window visible) {
        int side = PixelTile.SIZE;
        int stride = 1 << visible.detail();
        int center = stride / 2;
        var result = new HashMap<RasterPageAddress, List<Patch>>();
        for (var span : gesture) {
            int y = span.y() - center;
            if (y < 0 || y % stride != 0) continue;

            int row = y / stride;
            if (row < visible.top() * side || row >= visible.bottom() * side) continue;
            int start = Math.max(visible.left() * side, Math.ceilDiv(span.x() - center, stride));
            int end = Math.min(visible.right() * side, Math.ceilDiv(span.x() + span.length() - center, stride));
            while (start < end) {
                int right = Math.min(end, (start / side + 1) * side);
                var address = new RasterPageAddress(start / side, row / side, visible.detail());
                int offset = row % side * side + start % side;
                result.computeIfAbsent(address, ignored -> new ArrayList<>()).add(new Patch(offset, offset + right - start, span.color()));
                start = right;
            }
        }
        return result;
    }
}
