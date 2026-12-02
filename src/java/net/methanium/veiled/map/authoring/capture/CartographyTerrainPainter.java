package net.methanium.veiled.map.authoring.capture;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.server.runtime.*;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.methanium.veiled.server.runtime.VeiledOperationException;

/** Converts selected page cells into authoritative, terrain-colored spans. */
public final class CartographyTerrainPainter {
    private final CartographyBlockColorSampler sampler;

    public CartographyTerrainPainter(CartographyBlockColorSampler sampler) { this.sampler = sampler; }

    public List<PixelSpan> paintSurface(ServerLevel level, MapPage page, List<PixelSpan> coverage) {
        var rows = new TreeMap<Integer, BitSet>();
        long cellCount = 0;
        for (var span : coverage) {
            if (span.color() != 0xFFFFFFFF || span.y() >= page.height() || span.x() + span.length() > page.width())
                throw new IllegalArgumentException("Invalid terrain coverage mask");
            BitSet row = rows.computeIfAbsent(span.y(), ignored -> new BitSet(page.width()));
            int before = row.cardinality();
            row.set(span.x(), span.x() + span.length());
            cellCount += row.cardinality() - before;
            if (cellCount > CartographyLimits.TERRAIN_CELLS_PER_ACTION)
                throw VeiledOperationException.translated("screen.veiled.cartography.terrain_sample_limit");
        }
        var result = new ArrayList<PixelSpan>();
        for (var entry : rows.entrySet()) {
            int y = entry.getKey(); BitSet row = entry.getValue();
            for (int start = row.nextSetBit(0); start >= 0;) {
                int color = sample(level, page, start, y), end = start + 1;
                while (end < page.width() && row.get(end) && sample(level, page, end, y) == color) end++;
                result.add(new PixelSpan(start, y, end - start, color));
                if (result.size() > CartographyLimits.PIXEL_SPANS) throw new IllegalArgumentException("Terrain gesture has too many spans");
                start = row.nextSetBit(end);
            }
        }
        return List.copyOf(result);
    }

    private int sample(ServerLevel level, MapPage page, int x, int y) {
        var world = page.projection().unproject(new MapPoint(x + 0.5, y + 0.5));
        if (!Double.isFinite(world.x()) || !Double.isFinite(world.z())) throw new IllegalArgumentException("Invalid projected terrain position");
        return sampler.sampleSurface(level, Mth.floor(world.x()), Mth.floor(world.z()));
    }
}
