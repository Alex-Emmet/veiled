package net.methanium.veiled.client.navigation;

import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Tracks normalized local block snapshots and only revalidates edges near changed cells. */
final class ClientNavigationObstacleTracker {
    private static final double HALF_WIDTH = NavigationMovementProfile.BODY_WIDTH / 2;
    private static final double HEIGHT = NavigationMovementProfile.BODY_HEIGHT;
    private static final int OBSTACLE_RADIUS = 3;
    // Covers the six-block nearby-marker walk plus the body half-width from anywhere in the centre cell.
    private static final int SEED_RADIUS = 7;
    record Update(Object source, long baseRevision, long revision, NavigationObstacles obstacles,
            Map<NavigationEdge, Boolean> edgeChanges, Set<NavigationEdge> blockedEdges) {}
    record SeedCapture(NavigationSeedGeometry seed, boolean cacheable) {}
    private record Snapshot(Long2ObjectOpenHashMap<BlockState> states, Map<Long, List<AABB>> shapes,
            NavigationObstacles obstacles, boolean cacheable) {}
    private static final Comparator<AABB> BOX_ORDER = Comparator.comparingDouble((AABB box) -> box.minX)
        .thenComparingDouble(box -> box.minY).thenComparingDouble(box -> box.minZ)
        .thenComparingDouble(box -> box.maxX).thenComparingDouble(box -> box.maxY).thenComparingDouble(box -> box.maxZ);
    private final Object source = new Object();
    private final Map<NavigationEdge, Boolean> blocked = new IdentityHashMap<>();
    private ClientNavigationObservation.GeometryKey key;
    private PreparedNavigationGraph observedGraph;
    private Snapshot previous;
    private long revision;
    private Set<NavigationEdge> blockedEdges = Set.of();

    Update update(ClientLevel level, BlockPos center, PreparedNavigationGraph prepared) {
        var nextKey = new ClientNavigationObservation.GeometryKey(level, center);
        if (prepared == observedGraph && nextKey.equals(key) && previous.cacheable()) {
            PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_OBSTACLE_CACHE_HITS, 1);
            return new Update(source, revision, revision, previous.obstacles(), Map.of(), blockedEdges);
        }

        long started = ClientDiagnostics.start();
        long sampledCells = 0;
        try {
            NavigationGraph graph = prepared.graph();
            var snapshot = capture(level, center, OBSTACLE_RADIUS);
            var current = snapshot.states();
            sampledCells = current.size();
            var changed = new HashSet<Long>();
            for (var entry : current.long2ObjectEntrySet()) {
                long key = entry.getLongKey();
                if (previous == null || !Objects.equals(previous.states().get(key), entry.getValue())
                        || !Objects.equals(previous.shapes().get(key), snapshot.shapes().get(key))) changed.add(key);
            }
            if (previous != null) {
                for (long key : previous.states().keySet()) if (!current.containsKey(key)) changed.add(key);
            }
            var candidates = Collections.newSetFromMap(new IdentityHashMap<NavigationEdge, Boolean>());
            var covered = Collections.newSetFromMap(new IdentityHashMap<NavigationEdge, Boolean>());
            Vec3 centerPosition = Vec3.atCenterOf(center);
            for (int node : prepared.spatialIndex().within(graph, centerPosition, 7)) {
                for (var edge : graph.adjacency().get(node)) {
                    if (!insideObservedVolume(level, graph, edge, center)) continue;
                    covered.add(edge);
                    if (!blocked.containsKey(edge) || changed.stream().anyMatch(key -> intersects(edge, graph,
                            BlockPos.of(key)))) candidates.add(edge);
                }
            }
            var overlay = snapshot.obstacles();
            var evaluator = new WalkabilityEvaluator(new WorldCollisionAdapter() {
                @Override public boolean loaded(net.minecraft.world.phys.AABB bounds) { return true; }
                @Override public List<net.minecraft.world.phys.AABB> collisions(net.minecraft.world.phys.AABB bounds) {
                    return overlay.boxes().stream().filter(shape -> shape.intersects(bounds)).toList();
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
            key = nextKey;
            observedGraph = prepared;
            previous = snapshot;
            return new Update(source, base, revision, overlay, Collections.unmodifiableMap(updates), blockedEdges);
        } finally {
            ClientDiagnostics.finish(DiagnosticStage.NAVIGATION_OBSTACLES, started, sampledCells);
        }
    }

    static SeedCapture seedGeometry(ClientLevel level, BlockPos center) {
        long started = ClientDiagnostics.start();
        var snapshot = capture(level, center, SEED_RADIUS);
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
        var seed = new NavigationSeedGeometry(snapshot.obstacles(), climbable, portals, hazards, chunks, snapshot.shapes());
        ClientDiagnostics.finish(DiagnosticStage.NAVIGATION_OBSTACLES, started, snapshot.states().size());
        return new SeedCapture(seed, snapshot.cacheable());
    }

    private static Snapshot capture(ClientLevel level, BlockPos center, int radius) {
        var current = new Long2ObjectOpenHashMap<BlockState>();
        var shapes = new TreeMap<Long, List<AABB>>();
        boolean cacheable = true;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -2, -radius), center.offset(radius, 4, radius))) {
            if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            BlockState state = level.getBlockState(pos);
            current.put(pos.asLong(), state);
            if (state.getBlock().hasDynamicShape()) cacheable = false;
            var kind = NavigationBlockPolicy.classify(level, pos, state);
            List<AABB> boxes = switch (kind) {
                case AIR, CARPET, LADDER -> List.of();
                case HAZARD -> List.of(new AABB(pos));
                default -> {
                    if (kind == NavigationBlockPolicy.Kind.DOOR)
                        state = state.setValue(net.minecraft.world.level.block.DoorBlock.OPEN, true);
                    if (kind == NavigationBlockPolicy.Kind.TRAPDOOR && state.is(net.minecraft.tags.BlockTags.WOODEN_TRAPDOORS))
                        state = state.setValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN, true);
                    var at = pos.immutable();
                    yield state.getCollisionShape(level, pos, net.minecraft.world.phys.shapes.CollisionContext.empty())
                        .toAabbs().stream().map(box -> box.move(at)).distinct().sorted(BOX_ORDER).toList();
                }
            };
            shapes.put(pos.asLong(), boxes);
        }
        return new Snapshot(current, shapes, new NavigationObstacles(shapes.values().stream().flatMap(List::stream).toList()), cacheable);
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

    private static boolean intersects(NavigationEdge edge, NavigationGraph graph, BlockPos pos) {
        var bounds = new AABB(pos).inflate(HALF_WIDTH, HEIGHT, HALF_WIDTH);
        var from = graph.nodes().get(edge.from()).position();
        var passageBounds = new net.minecraft.world.phys.AABB(from, from);
        for (Vec3 point : edge.passage()) passageBounds = passageBounds.minmax(new net.minecraft.world.phys.AABB(point, point));
        return bounds.intersects(passageBounds);
    }
}
