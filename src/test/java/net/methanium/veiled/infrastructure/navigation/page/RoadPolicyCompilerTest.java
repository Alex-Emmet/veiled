package net.methanium.veiled.infrastructure.navigation.page;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.navigation.path.PathPortalDigest;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class RoadPolicyCompilerTest {
    @Test
    void collidingPointIdsAndManyDestinationsRetainCompleteIndependentPolicies(@TempDir Path directory) throws IOException {
        int edges = RoadIndex.POLICY_RECORDS_PER_PAGE + 3;
        var large = target(edges, 0);
        var small = target(-30, 65);
        try (var scratch = new NavigationScratchIndex(directory)) {
            var compiler = new RoadPolicyCompiler(scratch, () -> {});
            for (int i = 0; i < edges; i++) {
                compiler.road(road(i, i, i + 1), 0);
            }
            compiler.approach(terminal(edges, edges, large));
            for (int i = 1; i <= 65; i++) compiler.approach(terminal(edges + i, -30, target(-30, i)));

            var pages = new ArrayList<RoadIndex.Policy>();
            var key = DestinationKey.authored(large);
            assertEquals(3L, compiler.compile(key, (ordinal, page) -> {
                var asset = new RoadAssetKey.Policy(key, ordinal);
                assertEquals(page, RoadPageCodec.decode(asset, RoadPageCodec.encode(page),
                    PagedNavigationFile.ALL_APPROACHES_FORMAT, () -> {}));
                pages.add(page);
            }));
            var root = pages.getLast();
            assertEquals(List.of(new RoadIndex.PolicyRange(id(0), 0),
                new RoadIndex.PolicyRange(id(RoadIndex.POLICY_RECORDS_PER_PAGE), 1)), root.ranges());
            assertEquals(edges, pages.get((int) root.range(id(0))).hint(id(0)).cost());
            assertEquals(0, pages.get((int) root.range(id(edges))).hint(id(edges)).cost());
            assertEquals(-1L, root.range(id(-1)));

            pages.clear();
            assertEquals(1L, compiler.compile(DestinationKey.authored(small), (ordinal, page) -> pages.add(page)));
            assertEquals(List.of(new RoadIndex.DestinationHint(id(-30), 0, edges + 65, true, null, -1)),
                pages.getFirst().hints());
            assertEquals(0L, compiler.compile(DestinationKey.authored(target(-30, 66)), (ordinal, page) -> pages.add(page)));
        }
    }

    @Test
    void equalCostsPreferTheEndingTerminalBeforeTheImmediatePassage(@TempDir Path directory) throws IOException {
        var target = new PositionRegion(new PositionRegion(0, 1, 0, 0, 0, 2).target(), new UUID(0, 1));
        try (var scratch = new NavigationScratchIndex(directory)) {
            var compiler = new RoadPolicyCompiler(scratch, () -> {});
            compiler.road(road(1, 0, 1), 0);
            compiler.road(road(9, 0, -1), 0);
            compiler.road(road(8, 0, -1), 0);
            compiler.approach(terminal(200, 1, target));
            compiler.approach(terminal(100, -1, target));

            var expected = new RoadIndex.DestinationHint(id(0), 1, 8, false, id(-1), 0);
            assertEquals(1L, compiler.compile(DestinationKey.authored(target),
                (ordinal, page) -> assertEquals(expected, page.hint(id(0)))));
        }
    }

    private static RoadIndex.Descriptor road(long passage, int from, int to) {
        return new RoadIndex.Descriptor(passage, new UUID(0, passage), id(from), id(to), null, null,
            at(from), at(to), 1, 1, 1, 0, PathPortalDigest.EMPTY);
    }

    private static RoadIndex.Descriptor terminal(long passage, int point, PositionRegion target) {
        var position = at(point);
        return new RoadIndex.Descriptor(passage, null, id(point), null, DestinationKey.authored(target), target,
            position, position, 0, 0, 0, 0, PathPortalDigest.EMPTY);
    }

    private static PositionRegion target(int x, int id) {
        return new PositionRegion(new PositionRegion(x, 1, 0, 0, 0, .25).target(), new UUID(0, id));
    }

    private static Vec3 at(int x) { return new Vec3(x, 1, 0); }

    private static UUID id(int value) { return new UUID(value, value); }
}
