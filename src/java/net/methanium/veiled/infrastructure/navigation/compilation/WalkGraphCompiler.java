package net.methanium.veiled.infrastructure.navigation.compilation;

import static net.methanium.veiled.spatial.navigation.NavigationMovementProfile.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.LongFunction;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.navigation.direction.WalkGraph;
import net.methanium.veiled.infrastructure.navigation.direction.WalkGraphBuilder;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBoundaryClearance;
import net.methanium.veiled.infrastructure.navigation.geometry.WalkabilityEvaluator;
import net.methanium.veiled.position.boundary.BoundaryBox;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.Vec3;

/** Finds the walkable spots of a map, then every directed connection between them, one chunk column at a time. */
public final class WalkGraphCompiler {
    private static final double SURFACE_MERGE = .00001;
    /** No connection leads farther from its spot than this, including the body. */
    private static final double REACH = JUMP_REACH + BODY_WIDTH;

    private final CapturedMapGeometry geometry;
    private final Runnable checkpoint;
    private final CompiledMovementPlan boundary;
    private final HashMap<Long, List<Long>> chunks = new HashMap<>();

    private WalkGraphCompiler(CapturedMapGeometry geometry, Runnable checkpoint) {
        this.geometry = geometry;
        this.checkpoint = checkpoint;
        var map = geometry.definition();
        boundary = NavigationBoundaryClearance.compile(map.playArea(), map.boundaryContract());
        for (long section : geometry.sections().keySet())
            chunks.computeIfAbsent(ChunkPos.pack(SectionPos.x(section), SectionPos.z(section)), ignored -> new ArrayList<>()).add(section);
    }

    /** @param slots how many workers may compile this map at the same time */
    public static CompletableFuture<WalkGraph> compile(CapturedMapGeometry geometry, Executor worker, int slots, Runnable checkpoint) {
        return new WalkGraphCompiler(geometry, checkpoint).compile(worker, slots);
    }

    private CompletableFuture<WalkGraph> compile(Executor worker, int slots) {
        var keys = chunks.keySet().stream().sorted().toList();
        return each(keys, worker, slots, this::spots).thenApply(WalkGraphBuilder::new)
            .thenCompose(builder -> each(keys, worker, slots, chunk -> connect(chunk, builder)).thenApply(ignored -> builder.finish()));
    }

    /** Settles only after every worker has stopped, so the captured sections can be released safely. */
    private static <T> CompletableFuture<List<T>> each(List<Long> chunks, Executor worker, int slots, LongFunction<T> work) {
        var results = new AtomicReferenceArray<T>(chunks.size());
        var next = new AtomicInteger();
        var workers = new CompletableFuture<?>[Math.clamp(chunks.size(), 1, slots)];
        Runnable share = () -> {
            try {
                for (int index; (index = next.getAndIncrement()) < chunks.size(); ) results.set(index, work.apply(chunks.get(index)));
            } catch (Throwable failure) {
                next.set(chunks.size());
                throw failure;
            }
        };
        for (int slot = 0; slot < workers.length; slot++) {
            try {
                workers[slot] = CompletableFuture.runAsync(share, worker);
            } catch (RuntimeException rejected) {
                next.set(chunks.size());
                workers[slot] = CompletableFuture.failedFuture(rejected);
            }
        }
        return CompletableFuture.allOf(workers)
            .thenApply(ignored -> IntStream.range(0, chunks.size()).mapToObj(results::get).toList());
    }

    /** A detached copy of one chunk and its neighbors, so workers share no caches. */
    private CapturedMapGeometry around(long chunk) {
        checkpoint.run();
        var sections = new HashMap<Long, AcousticSectionSnapshot>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            for (long key : chunks.getOrDefault(ChunkPos.pack(ChunkPos.getX(chunk) + x, ChunkPos.getZ(chunk) + z), List.of()))
                sections.put(key, geometry.sections().get(key));
        }
        return new CapturedMapGeometry(geometry.definition(), sections);
    }

    /** The map border, or null if it is out of reach of this area. Most of a map then needs no border checks. */
    private CompiledMovementPlan border(double minX, double minZ, double maxX, double maxZ) {
        return boundary.contains(new BoundaryBox(minX - REACH, minZ - REACH, maxX + REACH, maxZ + REACH)) ? null : boundary;
    }

    private WalkGraphBuilder.Spots spots(long chunk) {
        var local = around(chunk);
        var world = new NavigationCollisionSnapshot(local);
        var evaluator = new WalkabilityEvaluator(world, BODY_WIDTH, BODY_HEIGHT);
        int minX = ChunkPos.getX(chunk) << 4, minZ = ChunkPos.getZ(chunk) << 4;
        var border = border(minX, minZ, minX + 16, minZ + 16);
        double highest = geometry.getMinY() + geometry.getHeight() - BODY_HEIGHT - .01;
        var surfaces = new HashMap<Long, TreeSet<Double>>();
        var ladders = new java.util.HashSet<Vec3>();
        for (var entry : local.sections().entrySet()) {
            long section = entry.getKey();
            var states = entry.getValue();
            int baseX = SectionPos.x(section) << 4, baseY = SectionPos.y(section) << 4, baseZ = SectionPos.z(section) << 4;
            states.forEachState((x, y, z, state) -> {
                int blockX = baseX + x, blockZ = baseZ + z;
                if (state.isAir() || blockX < minX - 1 || blockX > minX + 16 || blockZ < minZ - 1 || blockZ > minZ + 16) return;
                var pos = new BlockPos(blockX, baseY + y, blockZ);
                for (var box : world.supportShapes(pos)) {
                    if (box.maxY < geometry.getMinY() + .01 || box.maxY > highest) continue;
                    double radius = BODY_WIDTH / 2;
                    for (int cellX = (int) Math.ceil((box.minX - radius) * 2); cellX <= Math.floor((box.maxX + radius) * 2); cellX++)
                        for (int cellZ = (int) Math.ceil((box.minZ - radius) * 2); cellZ <= Math.floor((box.maxZ + radius) * 2); cellZ++)
                            if (owns(cellX, cellZ, minX, minZ))
                                surfaces.computeIfAbsent(ChunkPos.pack(cellX, cellZ), ignored -> new TreeSet<>()).add(box.maxY);
                }
                if ((state.getBlock() instanceof LadderBlock || state.getBlock() instanceof TrapDoorBlock)
                        && NavigationBlockPolicy.climbable(state, local.getBlockState(pos.below()))) {
                    // Sample every edge of the block, so each rung connects to platforms on any side.
                    for (int dx = 0; dx <= 2; dx++) for (int dy = 0; dy <= 2; dy++) for (int dz = 0; dz <= 2; dz++)
                        if (owns(blockX * 2 + dx, blockZ * 2 + dz, minX, minZ))
                            ladders.add(new Vec3(blockX + dx / 2.0, pos.getY() + dy / 2.0, blockZ + dz / 2.0));
                }
            });
        }

        var result = new WalkGraphBuilder.Spots();
        surfaces.forEach((column, heights) -> {
            double x = ChunkPos.getX(column) / 2.0, z = ChunkPos.getZ(column) / 2.0;
            if (border != null && !border.contains(NavigationBoundaryClearance.body(x, z))) return;
            double previous = Double.NEGATIVE_INFINITY;
            for (double y : heights) {
                if (y - previous < SURFACE_MERGE) continue;
                previous = y;
                var point = new Vec3(x, y, z);
                if (evaluator.standing(point)) result.add(point, false);
            }
        });
        for (var point : ladders) {
            if ((border == null || border.contains(NavigationBoundaryClearance.body(point.x, point.z))) && evaluator.climbing(point))
                result.add(point, true);
        }
        return result;
    }

    private static boolean owns(int cellX, int cellZ, int minX, int minZ) {
        return cellX >= minX * 2 && cellX < (minX + 16) * 2 && cellZ >= minZ * 2 && cellZ < (minZ + 16) * 2;
    }

    private Void connect(long chunk, WalkGraphBuilder builder) {
        var world = new NavigationCollisionSnapshot(around(chunk));
        int minX = ChunkPos.getX(chunk) << 4, minZ = ChunkPos.getZ(chunk) << 4;
        var connections = new Connections(world, builder, border(minX, minZ, minX + 16, minZ + 16));
        builder.forEachIn(chunk, connections::from);
        return null;
    }

    private final class Connections {
        private final NavigationCollisionSnapshot world;
        private final WalkabilityEvaluator evaluator;
        private final WalkGraphBuilder graph;
        private final boolean nearBorder;
        private CompiledMovementPlan border;
        private int visited;

        Connections(NavigationCollisionSnapshot world, WalkGraphBuilder graph, CompiledMovementPlan border) {
            this.world = world;
            this.graph = graph;
            evaluator = new WalkabilityEvaluator(world, BODY_WIDTH, BODY_HEIGHT);
            nearBorder = border != null;
        }

        void from(int spot) {
            if ((visited++ & 63) == 0) checkpoint.run();
            var arcs = graph.arcsOf(spot);
            var from = graph.position(spot);
            if (nearBorder) border = WalkGraphCompiler.this.border(from.x, from.z, from.x, from.z);
            if (graph.ladder(spot)) {
                climbs(spot, from, arcs, false);
                return;
            }

            for (int step = 0; step < WalkGraph.STEP_COUNT; step++) {
                if (!walk(spot, from, step, arcs)) jumps(spot, from, step, arcs);
            }
            climbs(spot, from, arcs, true);
        }

        private boolean walk(int spot, Vec3 from, int step, WalkGraphBuilder.Arcs arcs) {
            int target = graph.neighbor(spot, step);
            if (target < 0) return false;
            var to = graph.position(target);
            var passage = evaluator.level(from, to) ? Optional.of(List.of(to)) : evaluator.walk(from, to);
            if (passage.isEmpty() || !allowed(from, passage.get())) return false;
            arcs.step(step, target, cost(TraversalType.WALK, from, passage.get()));
            return true;
        }

        private void jumps(int spot, Vec3 from, int step, WalkGraphBuilder.Arcs arcs) {
            var accepted = new ArrayList<Vec3>();
            double stride = WalkGraph.stepLength(step);
            for (int count = 1; count * stride <= JUMP_REACH; count++) {
                for (int target : graph.column(spot, step, count)) {
                    if (graph.ladder(target)) continue;
                    var to = graph.position(target);
                    double horizontal = count * stride;
                    if (!withinJumpEnvelope(horizontal, to.y - from.y)
                            || horizontal > WALK_REACH && !canLaunchJump(horizontal, to.y - from.y)) continue;
                    // Past the first landing on a surface, walking on is never worse than a longer jump.
                    if (accepted.stream().anyMatch(landing -> Math.abs(landing.y - to.y) <= WALK_LANDING_WINDOW)) continue;
                    Optional<List<Vec3>> passage = evaluator.jump(from, to);
                    if (passage.isEmpty() || !allowed(from, passage.get())) continue;
                    arcs.other(target, TraversalType.JUMP, cost(TraversalType.JUMP, from, passage.get()));
                    accepted.add(to);
                }
            }
        }

        private void climbs(int spot, Vec3 from, WalkGraphBuilder.Arcs arcs, boolean onlyLadders) {
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                for (int target : graph.columnAt(spot, dx, dz)) {
                    if (target == spot || onlyLadders && !graph.ladder(target)) continue;
                    var to = graph.position(target);
                    if (Math.abs(to.y - from.y) > CLIMB_HEIGHT_LIMIT || Math.hypot(to.x - from.x, to.z - from.z) > CLIMB_REACH) continue;
                    var passage = evaluator.climb(from, to);
                    if (passage.isPresent() && allowed(from, passage.get()))
                        arcs.other(target, TraversalType.CLIMB, cost(TraversalType.CLIMB, from, passage.get()));
                }
            }
        }

        private double cost(TraversalType traversal, Vec3 from, List<Vec3> passage) {
            double cost = traversal.passageCost(from, passage);
            return world.wading(from) || world.wading(passage.getLast()) ? cost * WADING_COST : cost;
        }

        private boolean allowed(Vec3 from, List<Vec3> passage) {
            return NavigationBoundaryClearance.allows(border, from, passage);
        }
    }
}
