package net.methanium.veiled.client.navigation;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationObstacles;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import java.util.*;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Tracks normalized local block snapshots and only revalidates edges near changed cells. */
final class ClientNavigationObstacleTracker {
    private static final double HALF_WIDTH = NavigationMovementProfile.BODY_WIDTH / 2;
    private static final double HEIGHT = NavigationMovementProfile.BODY_HEIGHT;
    private static final int OBSTACLE_RADIUS = 3;
    // Covers the six-block nearby-marker walk plus the body half-width from anywhere in the centre cell.
    static final int SEED_RADIUS = 7;
    record Update(Object source, long baseRevision, long revision, NavigationObstacles obstacles,
            Map<NavigationEdge, Boolean> edgeChanges, Set<NavigationEdge> blockedEdges) {}
    private final Object source = new Object();
    private final ClientNavigationObservation.Region region = new ClientNavigationObservation.Region(OBSTACLE_RADIUS);
    private final CollisionSample sampler = new CollisionSample(OBSTACLE_RADIUS);
    private final Map<NavigationEdge, Boolean> blocked = new IdentityHashMap<>();
    private ClientNavigationObservation.Region.Key key;
    private PreparedNavigationGraph observedGraph;
    private CollisionSample.Snapshot previous;
    private long revision;
    private Set<NavigationEdge> blockedEdges = Set.of();

    Update update(ClientLevel level, BlockPos center, PreparedNavigationGraph prepared) {
        var nextKey = region.key(level, center);
        boolean sameRegionRevision = nextKey.equals(key);
        if (prepared == observedGraph && sameRegionRevision && previous.cacheable()) {
            PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_OBSTACLE_CACHE_HITS, 1);
            return new Update(source, revision, revision, previous.obstacles(), Map.of(), blockedEdges);
        }

        long started = ClientDiagnostics.start();
        long sampledCells = 0;
        try {
            NavigationGraph graph = prepared.graph();
            var snapshot = sampler.at(nextKey, key);
            if (prepared == observedGraph && snapshot == previous)
                return new Update(source, revision, revision, previous.obstacles(), Map.of(), blockedEdges);
            var current = snapshot.states();
            sampledCells = current.size();
            boolean allDirty = key == null || key.level() != level || key.tags() != nextKey.tags();
            var changed = new HashSet<Long>();
            for (var entry : current.long2ObjectEntrySet()) {
                long key = entry.getLongKey();
                if (allDirty || !Objects.equals(previous.states().get(key), entry.getValue())
                        || !Objects.equals(previous.shapes().get(key), snapshot.shapes().get(key))) changed.add(key);
            }
            if (previous != null) {
                for (long key : previous.states().keySet()) if (!current.containsKey(key)) changed.add(key);
            }
            var changedBounds = new ArrayList<AABB>();
            for (long cell : changed) {
                changedBounds.add(new AABB(BlockPos.of(cell)));
                changedBounds.addAll(snapshot.shapes().getOrDefault(cell, List.of()));
                if (previous != null) changedBounds.addAll(previous.shapes().getOrDefault(cell, List.of()));
            }
            var candidates = Collections.newSetFromMap(new IdentityHashMap<NavigationEdge, Boolean>());
            var covered = Collections.newSetFromMap(new IdentityHashMap<NavigationEdge, Boolean>());
            Vec3 centerPosition = Vec3.atCenterOf(center);
            for (int node : prepared.spatialIndex().within(graph, centerPosition, 7)) {
                for (var edge : graph.adjacency().get(node)) {
                    if (!insideObservedVolume(level, graph, edge, center)) continue;
                    covered.add(edge);
                    if (!blocked.containsKey(edge) || intersects(edge, graph, changedBounds)) candidates.add(edge);
                }
            }
            var overlay = snapshot.obstacles();
            var evaluator = new WalkabilityEvaluator(new WorldCollisionAdapter() {
                @Override public boolean loaded(net.minecraft.world.phys.AABB bounds) { return true; }
                @Override public List<net.minecraft.world.phys.AABB> collisions(net.minecraft.world.phys.AABB bounds) {
                    return overlay.collisions(bounds);
                }
                @Override public boolean climbable(Vec3 feet) {
                    for (var pos : BlockPos.betweenClosed(BlockPos.containing(feet.x - .00001, feet.y - .00001, feet.z - .00001),
                            BlockPos.containing(feet))) {
                        var state = current.get(pos.asLong());
                        if (state != null && NavigationBlockPolicy.climbable(state, current.get(pos.below().asLong()))) return true;
                    }
                    return false;
                }
            }, NavigationMovementProfile.BODY_WIDTH, HEIGHT);
            var updates = new IdentityHashMap<NavigationEdge, Boolean>();
            blocked.entrySet().removeIf(entry -> {
                if (covered.contains(entry.getKey())) return false;
                if (entry.getValue()) updates.put(entry.getKey(), false);
                return true;
            });
            for (var edge : candidates) {
                Vec3 from = graph.nodes().get(edge.from()).position();
                boolean nextBlocked = !overlay.allows(from, edge.passage());
                if (!nextBlocked && edge.traversal() == TraversalType.CLIMB) {
                    Vec3 previous = from;
                    for (var point : edge.passage()) {
                        if (!evaluator.climbSegment(previous, point)) { nextBlocked = true; break; }
                        previous = point;
                    }
                }
                Boolean old = blocked.put(edge, nextBlocked);
                if (Boolean.TRUE.equals(old) != nextBlocked) updates.put(edge, nextBlocked);
            }
            if (!updates.isEmpty()) {
                var nextBlockedEdges = Collections.newSetFromMap(new IdentityHashMap<NavigationEdge, Boolean>());
                blocked.forEach((edge, obstructed) -> {
                    if (obstructed) nextBlockedEdges.add(edge);
                });
                blockedEdges = Collections.unmodifiableSet(nextBlockedEdges);
            }
            long base = revision;
            if (prepared != observedGraph || !changed.isEmpty()) revision = Math.incrementExact(revision);
            region.unknownDependencies(!snapshot.cacheable());
            key = nextKey;
            observedGraph = prepared;
            previous = snapshot;
            return new Update(source, base, revision, overlay, Collections.unmodifiableMap(updates), blockedEdges);
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.NAVIGATION_OBSTACLES, started, sampledCells);
        }
    }

    static NavigationSeedGeometry seedGeometry(CollisionSample.Snapshot snapshot) {
        var climbable = new HashSet<BlockPos>();
        var portals = new HashSet<BlockPos>();
        var hazards = new HashSet<BlockPos>();
        var chunks = new HashSet<Long>();
        for (var entry : snapshot.states().long2ObjectEntrySet()) {
            var pos = BlockPos.of(entry.getLongKey());
            var state = entry.getValue();
            chunks.add(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
            if (NavigationBlockPolicy.climbable(state, snapshot.states().get(pos.below().asLong()))) climbable.add(pos);
            if (state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door && door.type().canOpenByHand()
                    || state.is(net.minecraft.tags.BlockTags.WOODEN_TRAPDOORS)) portals.add(pos);
            if (!state.getFluidState().isEmpty() || NavigationHazards.isHazard(state)) hazards.add(pos);
        }
        return new NavigationSeedGeometry(snapshot.obstacles(), climbable, portals, hazards, chunks, snapshot.shapes());
    }

    private static boolean insideObservedVolume(ClientLevel level, NavigationGraph graph, NavigationEdge edge, BlockPos center) {
        double minX = graph.nodes().get(edge.from()).position().x, maxX = minX;
        double minY = graph.nodes().get(edge.from()).position().y, maxY = minY;
        double minZ = graph.nodes().get(edge.from()).position().z, maxZ = minZ;
        for (Vec3 point : edge.passage()) {
            minX = Math.min(minX, point.x); maxX = Math.max(maxX, point.x);
            minY = Math.min(minY, point.y); maxY = Math.max(maxY, point.y);
            minZ = Math.min(minZ, point.z); maxZ = Math.max(maxZ, point.z);
        }
        if (!(minX - HALF_WIDTH >= center.getX() - OBSTACLE_RADIUS && maxX + HALF_WIDTH <= center.getX() + OBSTACLE_RADIUS + 1
            && minZ - HALF_WIDTH >= center.getZ() - OBSTACLE_RADIUS && maxZ + HALF_WIDTH <= center.getZ() + OBSTACLE_RADIUS + 1
            && minY >= center.getY() - 2 && maxY + HEIGHT <= center.getY() + 5)) return false;
        int minChunkX = ((int) Math.floor(minX - HALF_WIDTH)) >> 4, maxChunkX = ((int) Math.floor(maxX + HALF_WIDTH)) >> 4;
        int minChunkZ = ((int) Math.floor(minZ - HALF_WIDTH)) >> 4, maxChunkZ = ((int) Math.floor(maxZ + HALF_WIDTH)) >> 4;
        for (int x = minChunkX; x <= maxChunkX; x++) for (int z = minChunkZ; z <= maxChunkZ; z++)
            if (!level.hasChunk(x, z)) return false;
        return true;
    }

    private static boolean intersects(NavigationEdge edge, NavigationGraph graph, List<AABB> changes) {
        if (changes.isEmpty()) return false;
        var from = graph.nodes().get(edge.from()).position();
        var passageBounds = new AABB(from, from);
        for (Vec3 point : edge.passage()) passageBounds = passageBounds.minmax(new AABB(point, point));
        var body = passageBounds.inflate(HALF_WIDTH, HEIGHT, HALF_WIDTH);
        return changes.stream().anyMatch(body::intersects);
    }

    static final class CollisionSample {
        record Snapshot(Long2ObjectOpenHashMap<BlockState> states, Map<Long, List<AABB>> shapes,
                NavigationObstacles obstacles, List<BlockPos> dynamic) {
            boolean cacheable() { return dynamic.isEmpty(); }
        }

        private static final Comparator<AABB> BOX_ORDER = Comparator.comparingDouble((AABB box) -> box.minX)
            .thenComparingDouble(box -> box.minY).thenComparingDouble(box -> box.minZ)
            .thenComparingDouble(box -> box.maxX).thenComparingDouble(box -> box.maxY).thenComparingDouble(box -> box.maxZ);

        private final int radius;
        private Snapshot latest;

        CollisionSample(int radius) { this.radius = radius; }

        Snapshot at(ClientNavigationObservation.Region.Key next, ClientNavigationObservation.Region.Key previous) {
            var level = next.level();
            if (next.equals(previous)) return latest = refreshDynamic(level);
            var center = next.center();
            var old = previous != null && previous.level() == level && previous.tags() == next.tags() ? latest : null;
            var states = new Long2ObjectOpenHashMap<BlockState>();
            var shapes = new TreeMap<Long, List<AABB>>();
            var dynamic = new ArrayList<BlockPos>();
            for (var pos : BlockPos.betweenClosed(center.offset(-radius, -ClientNavigationObservation.Region.BELOW, -radius),
                    center.offset(radius, ClientNavigationObservation.Region.ABOVE, radius))) {
                if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
                var state = level.getBlockState(pos);
                long key = pos.asLong();
                states.put(key, state);
                boolean stable = stable(state);
                if (!stable) dynamic.add(pos.immutable());
                shapes.put(key, stable && old != null && old.states().get(key) == state
                    ? old.shapes().get(key) : boxes(level, pos, state));
            }
            return latest = snapshot(states, shapes, List.copyOf(dynamic));
        }

        private Snapshot refreshDynamic(ClientLevel level) {
            TreeMap<Long, List<AABB>> updated = null;
            for (var pos : latest.dynamic()) {
                long key = pos.asLong();
                var boxes = boxes(level, pos, latest.states().get(key));
                if (!boxes.equals(latest.shapes().get(key))) {
                    if (updated == null) updated = new TreeMap<>(latest.shapes());
                    updated.put(key, boxes);
                }
            }
            return updated == null ? latest : snapshot(latest.states(), updated, latest.dynamic());
        }

        private static Snapshot snapshot(Long2ObjectOpenHashMap<BlockState> states, Map<Long, List<AABB>> shapes, List<BlockPos> dynamic) {
            return new Snapshot(states, shapes, new NavigationObstacles(shapes.values().stream().flatMap(List::stream).toList()), dynamic);
        }

        private static boolean stable(BlockState state) {
            if (state.isAir() || state.is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER)) return true;
            var block = state.getBlock();
            // Vanilla's non-dynamic shapes are state-local. Unknown blocks keep live dependency checks.
            return !block.hasDynamicShape() && BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft");
        }

        private static List<AABB> boxes(ClientLevel level, BlockPos pos, BlockState state) {
            var kind = NavigationBlockPolicy.classify(level, pos, state);
            return switch (kind) {
                case AIR, CARPET, LADDER -> List.of();
                case HAZARD -> List.of(new AABB(pos));
                default -> {
                    if (kind == NavigationBlockPolicy.Kind.DOOR) state = state.setValue(DoorBlock.OPEN, true);
                    if (kind == NavigationBlockPolicy.Kind.TRAPDOOR && state.is(BlockTags.WOODEN_TRAPDOORS))
                        state = state.setValue(TrapDoorBlock.OPEN, true);
                    yield state.getCollisionShape(level, pos, CollisionContext.empty()).toAabbs().stream()
                        .map(box -> box.move(pos)).distinct().sorted(BOX_ORDER).toList();
                }
            };
        }
    }
}
