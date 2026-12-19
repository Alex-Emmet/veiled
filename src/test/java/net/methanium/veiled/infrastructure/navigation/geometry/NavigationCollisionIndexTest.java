package net.methanium.veiled.infrastructure.navigation.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class NavigationCollisionIndexTest {
    @Test void matchesFlatCollisionAndSweepQueries() {
        var random = new Random(370016);
        var boxes = new ArrayList<AABB>();
        for (int i = 0; i < 128; i++) {
            var start = randomPosition(random);
            boxes.add(new AABB(start, start.add(random.nextDouble(2.5), random.nextDouble(2), random.nextDouble(2.5))));
        }
        var protruding = new AABB(-2.75, 0, -.2, -1.75, 2, .2);
        boxes.add(protruding);
        boxes.add(protruding);
        var oversized = new ArrayList<>(boxes);
        oversized.add(new AABB(-500, -500, -500, 500, -450, 500));
        for (var fixture : List.<List<AABB>>of(boxes, oversized, List.of())) {
            var obstacles = new NavigationObstacles(fixture);
            assertEquals(new NavigationObstacles(fixture), obstacles);
            var boundary = new AABB(-2, 0, -1, -1, 2, 1);
            assertEquals(flat(fixture, boundary), obstacles.collisions(boundary));
            var wide = new AABB(-67_108_864, -4096, -67_108_864, 67_108_862, 4094, 67_108_862);
            assertEquals(flat(fixture, wide), obstacles.collisions(wide));
            for (int i = 0; i < 300; i++) {
                var from = randomPosition(random);
                var to = from.add(random.nextDouble(-2, 2), random.nextDouble(-1, 1), random.nextDouble(-2, 2));
                var query = new AABB(from, to);
                assertEquals(flat(fixture, query), obstacles.collisions(query));
                assertEquals(NavigationSweep.clear(from, to, fixture, .6, 1.8),
                    NavigationSweep.clear(from, to, obstacles, .6, 1.8));
                assertEquals(NavigationSweep.clearContinuous(from, to, fixture, .6, 1.8),
                    NavigationSweep.clearContinuous(from, to, obstacles, .6, 1.8));
            }
        }
    }

    @Test void walkingAndSupportUseTheSameGeometryAsTheFlatAdapter() {
        var boxes = new ArrayList<AABB>();
        for (int x = -4; x < 5; x++) for (int z = -4; z < 5; z++) boxes.add(new AABB(x, -1, z, x + 1, 0, z + 1));
        boxes.add(new AABB(1.75, 0, 0, 2, .5, 1));
        boxes.add(new AABB(-1.25, 0, 0, -.75, 2.25, 1));
        var geometry = new NavigationSeedGeometry(new NavigationObstacles(boxes), Set.of(), Set.of(), Set.of(),
            Set.of(ChunkPos.pack(-1, -1), ChunkPos.pack(-1, 0), ChunkPos.pack(0, -1), ChunkPos.pack(0, 0)));
        var flat = new WalkabilityEvaluator(new WorldCollisionAdapter() {
            @Override public boolean loaded(AABB bounds) { return geometry.loaded(bounds); }
            @Override public List<AABB> collisions(AABB bounds) { return flat(boxes, bounds); }
        }, .6, 1.8);
        var indexed = new WalkabilityEvaluator(geometry, .6, 1.8);
        var origin = new Vec3(.5, 0, .5);
        for (var point : List.of(origin, new Vec3(1.5, 0, .5), new Vec3(-1, 0, .5), new Vec3(.5, .5, .5))) {
            assertEquals(flat.standing(point), indexed.standing(point));
            assertEquals(flat.walk(origin, point), indexed.walk(origin, point));
        }
    }

    private static Vec3 randomPosition(Random random) {
        return new Vec3(random.nextDouble(-6, 6), random.nextDouble(-4, 4), random.nextDouble(-6, 6));
    }

    private static List<AABB> flat(List<AABB> boxes, AABB bounds) {
        return boxes.stream().filter(box -> box.intersects(bounds)).toList();
    }
}
