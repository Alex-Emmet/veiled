package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/** Immutable derived index, built on the artifact worker and shared with route workers. */
public final class NavigationSpatialIndex {
    private static final double MAX_DISTANCE_SQR = 2.25;
    private final Long2ObjectOpenHashMap<int[]> byChunk;
    private NavigationSpatialIndex(Long2ObjectOpenHashMap<int[]> byChunk) { this.byChunk = byChunk; }
    public static NavigationSpatialIndex build(NavigationGraph graph) {
        var temporary = new Long2ObjectOpenHashMap<IntArrayList>();
        for (var node : graph.nodes()) {
            if ((node.id() & 255) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            var pos = node.position();
            temporary.computeIfAbsent(ChunkPos.pack(Mth.floor(pos.x) >> 4, Mth.floor(pos.z) >> 4), ignored -> new IntArrayList()).add(node.id());
        }
        var result = new Long2ObjectOpenHashMap<int[]>();
        int buckets = 0;
        for (var entry : temporary.long2ObjectEntrySet()) {
            if ((buckets++ & 255) == 0 && Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            result.put(entry.getLongKey(), entry.getValue().toIntArray());
        }
        return new NavigationSpatialIndex(result);
    }
    int bucketCount() { return byChunk.size(); }

    public int nearest(NavigationGraph graph, Vec3 origin, NavigationObstacles obstacles) {
        return nearest(graph, origin, obstacles, false);
    }
    public int nearest(NavigationGraph graph, Vec3 origin, NavigationObstacles obstacles, boolean climbing) {
        int centerX = Mth.floor(origin.x) >> 4, centerZ = Mth.floor(origin.z) >> 4;
        int radius = (int) Math.ceil(Math.sqrt(MAX_DISTANCE_SQR) / 16);
        int best = -1;
        double nearest = MAX_DISTANCE_SQR;
        for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
            int[] ids = byChunk.get(ChunkPos.pack(centerX + dx, centerZ + dz));
            if (ids == null) continue;
            for (int id : ids) {
                if ((graph.nodes().get(id).kind() == NavigationNodeKind.LADDER) != climbing) continue;
                var position = graph.nodes().get(id).position();
                if (Math.abs(position.y - origin.y) > .6) continue;
                double distance = position.distanceToSqr(origin);
                if (distance >= MAX_DISTANCE_SQR || distance > nearest || distance == nearest && id > best) continue;
                if (!obstacles.allows(origin, List.of(position))) continue;
                nearest = distance; best = id;
            }
        }
        return best;
    }

    public int[] within(NavigationGraph graph, Vec3 center, double radius) {
        int chunkX = Mth.floor(center.x) >> 4, chunkZ = Mth.floor(center.z) >> 4;
        int chunkRadius = (int) Math.ceil(radius / 16) + 1;
        var result = new IntArrayList();
        double radiusSquared = radius * radius;
        for (int dx = -chunkRadius; dx <= chunkRadius; dx++) for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
            int[] ids = byChunk.get(ChunkPos.pack(chunkX + dx, chunkZ + dz));
            if (ids == null) continue;
            for (int id : ids) if (graph.nodes().get(id).position().distanceToSqr(center) <= radiusSquared) result.add(id);
        }
        return result.toIntArray();
    }
}
