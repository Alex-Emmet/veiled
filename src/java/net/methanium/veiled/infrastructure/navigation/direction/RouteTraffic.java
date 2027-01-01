package net.methanium.veiled.infrastructure.navigation.direction;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Counts how many guided routes pass each part of a map. */
final class RouteTraffic {
    private static final int TILE_BLOCKS = 8;

    private final WalkGraph graph;
    private final Long2IntOpenHashMap routes = new Long2IntOpenHashMap();

    RouteTraffic(WalkGraph graph) { this.graph = graph; }

    /** Counts moving routes to this destination once per tile. */
    void follow(byte[] directions, List<Integer> origins, Runnable checkpoint) {
        var passed = new LongOpenHashSet();
        int visited = 0;
        for (int origin : origins) {
            if (directions[origin] == DirectionSearch.GOAL || directions[origin] == DirectionSearch.UNREACHABLE) continue;
            passed.clear();
            for (int spot = origin; ; ) {
                if ((visited++ & 4095) == 0) checkpoint.run();
                passed.add(BlockPos.asLong(Math.floorDiv(graph.cellX[spot], 2 * TILE_BLOCKS),
                    Math.floorDiv(graph.heights[spot], WalkGraph.HEIGHT_SCALE * TILE_BLOCKS),
                    Math.floorDiv(graph.cellZ[spot], 2 * TILE_BLOCKS)));
                if (directions[spot] == DirectionSearch.GOAL) break;
                int arc = graph.firstArc[spot];
                while (graph.codes[arc] != directions[spot]) arc++;
                spot = graph.targets[arc];
            }
            passed.forEach(tile -> routes.addTo(tile, 1));
        }
    }

    void add(RouteTraffic other) { other.routes.long2IntEntrySet().forEach(entry -> routes.addTo(entry.getLongKey(), entry.getIntValue())); }

    /** The routes through the busiest tile at or next to a position. */
    int near(Vec3 position) {
        int x = (int) Math.floor(position.x / TILE_BLOCKS);
        int y = (int) Math.floor(position.y / TILE_BLOCKS);
        int z = (int) Math.floor(position.z / TILE_BLOCKS);
        int busiest = 0;
        for (int dx = -1; dx <= 1; dx++)
            for (int dy = -1; dy <= 1; dy++)
                for (int dz = -1; dz <= 1; dz++)
                    busiest = Math.max(busiest, routes.get(BlockPos.asLong(x + dx, y + dy, z + dz)));
        return busiest;
    }
}
