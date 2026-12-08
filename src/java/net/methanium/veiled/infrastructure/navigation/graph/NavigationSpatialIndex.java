package net.methanium.veiled.infrastructure.navigation.graph;

import net.methanium.veiled.spatial.navigation.page.NavigationNodeKind;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NavigableMap;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.TreeMap;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.methanium.veiled.map.model.position.PositionRegion;

/** Immutable derived index, built on the artifact worker and shared with route workers. */
public final class NavigationSpatialIndex {
    private static final double MAX_DISTANCE_SQR = 2.25;
    private final NavigableMap<Integer, NavigableMap<Integer, int[]>> byChunk;
    private final int buckets;
    private NavigationSpatialIndex(NavigableMap<Integer, NavigableMap<Integer, int[]>> byChunk, int buckets) {
        this.byChunk = byChunk;
        this.buckets = buckets;
    }
    public static NavigationSpatialIndex build(NavigationGraph graph) {
        return build(graph, () -> {});
    }

    static NavigationSpatialIndex build(NavigationGraph graph, Runnable checkpoint) {
        var temporary = new TreeMap<Integer, NavigableMap<Integer, IntArrayList>>();
        for (var node : graph.nodes()) {
            NavigationGraphValidator.checkInterrupted(node.id(), checkpoint);
            var pos = node.position();
            temporary.computeIfAbsent(Mth.floor(pos.x) >> 4, ignored -> new TreeMap<>())
                .computeIfAbsent(Mth.floor(pos.z) >> 4, ignored -> new IntArrayList()).add(node.id());
        }
        var result = new TreeMap<Integer, NavigableMap<Integer, int[]>>();
        int buckets = 0;
        for (var row : temporary.entrySet()) {
            var columns = new TreeMap<Integer, int[]>();
            for (var bucket : row.getValue().entrySet()) {
                NavigationGraphValidator.checkInterrupted(buckets++, checkpoint);
                columns.put(bucket.getKey(), bucket.getValue().toIntArray());
            }
            result.put(row.getKey(), columns);
        }
        return new NavigationSpatialIndex(result, buckets);
    }
    int bucketCount() { return buckets; }

    private int[] bucket(int x, int z) {
        var row = byChunk.get(x);
        return row == null ? null : row.get(z);
    }

    public PrimitiveIterator.OfInt goalCandidates(PositionRegion target) {
        int minX = (int) Math.floor((target.x() - target.radius()) / 16);
        int maxX = (int) Math.floor((target.x() + target.radius()) / 16);
        int minZ = (int) Math.floor((target.z() - target.radius()) / 16);
        int maxZ = (int) Math.floor((target.z() + target.radius()) / 16);
        var rows = byChunk.subMap(minX, true, maxX, true).values().iterator();
        return new PrimitiveIterator.OfInt() {
            private Iterator<int[]> columns = java.util.Collections.emptyIterator();
            private int[] nodes = new int[0];
            private int index;

            @Override
            public boolean hasNext() {
                while (index == nodes.length) {
                    if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                    if (!columns.hasNext()) {
                        if (!rows.hasNext()) return false;
                        columns = rows.next().subMap(minZ, true, maxZ, true).values().iterator();
                        continue;
                    }
                    nodes = columns.next();
                    index = 0;
                }
                return true;
            }

            @Override
            public int nextInt() {
                if (!hasNext()) throw new NoSuchElementException();
                return nodes[index++];
            }
        };
    }

    public int nearest(NavigationGraph graph, Vec3 origin, NavigationObstacles obstacles) {
        return nearest(graph, origin, obstacles, false);
    }
    public int nearest(NavigationGraph graph, Vec3 origin, NavigationObstacles obstacles, boolean climbing) {
        int centerX = Mth.floor(origin.x) >> 4, centerZ = Mth.floor(origin.z) >> 4;
        int radius = (int) Math.ceil(Math.sqrt(MAX_DISTANCE_SQR) / 16);
        int best = -1;
        double nearest = MAX_DISTANCE_SQR;
        for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
            int[] ids = bucket(centerX + dx, centerZ + dz);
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
            int[] ids = bucket(chunkX + dx, chunkZ + dz);
            if (ids == null) continue;
            for (int id : ids) if (graph.nodes().get(id).position().distanceToSqr(center) <= radiusSquared) result.add(id);
        }
        return result.toIntArray();
    }
}
