package net.methanium.veiled.infrastructure.navigation.direction;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.zip.DataFormatException;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRouteBuilder;
import net.methanium.veiled.infrastructure.navigation.display.DisplayTerrain;
import net.methanium.veiled.infrastructure.navigation.display.GuidanceLine;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Follows a route across a made-up floor, so the first real one does not stall a frame while its code is still cold. */
public final class RoutePractice {
    private static final int FLOOR_BLOCKS = 24;
    private static final int ROUNDS = 40;
    private static final AABB WALL = new AABB(10, 0, 0, 12, 3, 16);

    private RoutePractice() {}

    public static void run(BooleanSupplier stopping) throws DataFormatException {
        var world = new WorldCollisionAdapter() {
            @Override public boolean loaded(AABB bounds) { return true; }

            @Override public List<AABB> collisions(AABB bounds) {
                var found = new ArrayList<AABB>();
                for (int x = (int) Math.floor(bounds.minX); x <= Math.floor(bounds.maxX); x++)
                    for (int z = (int) Math.floor(bounds.minZ); z <= Math.floor(bounds.maxZ); z++) {
                        var floor = new AABB(x, -1, z, x + 1, 0, z + 1);
                        if (floor.intersects(bounds)) found.add(floor);
                    }
                if (WALL.intersects(bounds)) found.add(WALL);
                return found;
            }
        };

        var spots = new WalkGraphBuilder.Spots();
        for (int x = 1; x < FLOOR_BLOCKS * 2; x++) for (int z = 1; z < FLOOR_BLOCKS * 2; z++) {
            var point = new Vec3(x / 2.0, 0, z / 2.0);
            if (!WALL.inflate(.3, 0, .3).contains(point)) spots.add(point, false);
        }
        var builder = new WalkGraphBuilder(List.of(spots));
        for (int chunkX = 0; chunkX < 2; chunkX++) for (int chunkZ = 0; chunkZ < 2; chunkZ++)
            builder.forEachIn(ChunkPos.pack(chunkX, chunkZ), spot -> {
                var arcs = builder.arcsOf(spot);
                for (int step = 0; step < WalkGraph.STEP_COUNT; step++) {
                    int target = builder.neighbor(spot, step);
                    if (target >= 0) arcs.step(step, target, WalkGraph.stepLength(step));
                }
            });
        var graph = builder.finish();
        int goal = graph.firstAt(FLOOR_BLOCKS * 2 - 4, 4);
        var directions = new DirectionSearch(graph, graph.lengths, new int[graph.size()])
            .directions(List.of(new DirectionSearch.Goal(goal, 0)), 0, null, () -> {});

        long region = WalkField.regionAt(0, 0);
        var field = new WalkField();
        field.put(region, SpotRegion.decode(RegionCodec.encode(graph, new byte[graph.size()], 0, graph.size())));
        var map = new DirectionMap();
        map.put(region, directions);

        var terrain = new DisplayTerrain(world, pos -> false, null, field::house);
        for (int round = 0; round < ROUNDS && !stopping.getAsBoolean(); round++) {
            var route = new GuidedRoute(field, map, FLOOR_BLOCKS);
            for (int step = 0; step < 4; step++) route.update(new Vec3(2.1 + step * .2, 0, 2.1 + step * .2), false, terrain, null);
            var line = new DisplayRouteBuilder(route.route(), route.kept(), terrain, null);
            while (!line.advance(128)) if (stopping.getAsBoolean()) return;
            GuidanceLine.raise(line.result(), world);
        }
    }
}
