package net.methanium.veiled.map.authoring.capture;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;

/** Converts selected page cells into authoritative, terrain-colored spans. */
public final class CartographyTerrainPainter {
    private final CartographyBlockColorSampler sampler;

    public CartographyTerrainPainter(CartographyBlockColorSampler sampler) { this.sampler = sampler; }

    public Capture begin(ServerLevel level, MapPage page, List<PixelSpan> coverage) {
        return new Capture(page.projection(), SparseTerrainCoverage.normalize(page.width(), page.height(), coverage).runs(),
            sampler.begin(level));
    }

    public List<PixelSpan> paintSurface(ServerLevel level, MapPage page, List<PixelSpan> coverage) {
        var capture = begin(level, page, coverage);
        capture.advance(new WorldWorkBudget(() -> 0L, 1, Integer.MAX_VALUE, 1));
        return capture.spans();
    }

    public static final class Capture {
        private final MapProjection projection;
        private final List<SparseTerrainCoverage.Run> runs;
        private final CartographyBlockColorSampler.Read terrain;
        private final List<PixelSpan> spans = new ArrayList<>();
        private CartographyBlockColorSampler.Sample sample;
        private int runIndex, x, color, start;
        private boolean complete;

        private Capture(MapProjection projection, List<SparseTerrainCoverage.Run> runs, CartographyBlockColorSampler.Read terrain) {
            this.projection = projection;
            this.runs = runs;
            this.terrain = terrain;
            if (!runs.isEmpty()) x = start = runs.getFirst().fromX();
        }

        public boolean advance(WorldWorkBudget budget) {
            while (runIndex < runs.size()) {
                var run = runs.get(runIndex);
                int y = run.y();
                if (sample == null) {
                    if (!budget.canProbe()) return false;
                    var world = projection.unproject(new MapPoint(x + 0.5, y + 0.5));
                    if (!Double.isFinite(world.x()) || !Double.isFinite(world.z()))
                        throw new IllegalArgumentException("Invalid projected terrain position");
                    sample = terrain.surface(Mth.floor(world.x()), Mth.floor(world.z()));
                }
                if (!sample.advance(budget)) return false;
                int nextColor = sample.color();
                sample = null;
                if (x > start && nextColor != color) {
                    spans.add(new PixelSpan(start, y, x - start, color));
                    start = x;
                }
                color = nextColor;
                if (++x == run.toXExclusive()) {
                    spans.add(new PixelSpan(start, y, x - start, color));
                    if (++runIndex < runs.size()) x = start = runs.get(runIndex).fromX();
                }
            }
            complete = terrain.validate(budget);
            return complete;
        }

        public List<PixelSpan> spans() {
            if (!complete) throw new IllegalStateException("Terrain capture is incomplete");
            return List.copyOf(spans);
        }
    }
}
