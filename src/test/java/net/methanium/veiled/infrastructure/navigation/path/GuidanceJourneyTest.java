package net.methanium.veiled.infrastructure.navigation.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.navigation.graph.TraversalType;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class GuidanceJourneyTest {
    @Test
    void keepsTheBendAndOverlapWhenAdvancingTheDisplayWindow() throws IOException {
        var pieces = IntStream.range(0, 300)
            .mapToObj(index -> new CompiledPathPiece(position(index), TraversalType.WALK, 1,
                List.of(position(index + 1)), List.of()))
            .toList();
        var assets = new Assets(pieces);
        var road = new PathPassage(false, 0, position(0), position(300), 300, 300, 2);
        var terminal = new PathPassage(true, 0, position(300), position(300), 0, 0, 0);
        var journey = new GuidanceJourney(new NavigationRoute(List.of(position(0))), Set.of(), List.of(road, terminal));
        var builder = journey.new WindowBuilder(null);

        var first = builder.advance(assets, new PathWork(300));
        assertEquals(0, assets.leases);
        assertFalse(first.last());
        assertEquals(256, first.route().segments().size());
        assertEquals(position(150), first.route().waypoints().get(150));
        assertEquals(position(151), first.route().waypoints().get(151));

        assets.loaded = false;
        var following = journey.new WindowBuilder(first);
        assertNull(following.advance(assets, new PathWork(300)));
        assertEquals(0, assets.leases);
        assertEquals(new PathAssetKey.ConnectionChunk(0, 1), following.awaiting());

        assets.loaded = true;
        var last = following.advance(assets, new PathWork(300));
        assertEquals(0, assets.leases);
        assertTrue(last.last());
        assertEquals(252, last.startSegment());
        assertEquals(first.route().waypoints().subList(252, 257), last.route().waypoints().subList(0, 5));
        assertEquals(position(300), last.route().waypoints().getLast());
        assertTrue(last.route().segments().stream().allMatch(traversal -> traversal == TraversalType.WALK));
    }

    private static Vec3 position(int index) {
        return new Vec3(Math.min(index, 150), 1, Math.max(index - 150, 0));
    }

    private static final class Assets implements PathGraphAccess {
        private final List<CompiledPathPiece> pieces;
        private boolean loaded = true;
        private int leases;

        Assets(List<CompiledPathPiece> pieces) { this.pieces = pieces; }

        @Override public boolean hasCatalogue() { return true; }
        @Override public Asset<PathCatalogue> catalogue() { throw new UnsupportedOperationException(); }

        @Override public Asset<List<CompiledPathPiece>> chunk(PathAssetKey key) {
            boolean first = key.equals(new PathAssetKey.ConnectionChunk(0, 0));
            if (!first && !loaded) return new Asset.Missing<>();
            leases++;
            var chunk = first ? pieces.subList(0, 260) : pieces.subList(260, 300);
            return new Asset.Available<>(chunk, () -> leases--);
        }
    }
}
