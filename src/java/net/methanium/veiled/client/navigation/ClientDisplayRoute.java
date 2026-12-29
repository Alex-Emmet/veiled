package net.methanium.veiled.client.navigation;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRoute;
import net.methanium.veiled.infrastructure.navigation.display.DisplayRouteBuilder;
import net.methanium.veiled.infrastructure.navigation.display.DisplayTerrain;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationBlockPolicy;
import net.methanium.veiled.infrastructure.navigation.geometry.WorldCollisionAdapter;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.GuidanceTarget;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Builds the accepted route's display corners within a fixed amount of work per client tick. */
final class ClientDisplayRoute {
    private static final int STRIDES_PER_TICK = 128;

    record Request(ClientLevel level, GuidanceTarget target, NavigationRoute path, Set<Vec3> kept, CompiledMovementPlan boundary) {}

    private Request request, shownFor;
    private Terrain terrain;
    private DisplayRouteBuilder builder;
    private DisplayRoute shown;
    private boolean stale;

    void show(Request next) {
        if (next.equals(request)) {
            if (next.equals(shownFor)) NavigationPathRenderer.display(shown);
            return;
        }
        request = next;
        start();
    }

    void tick() {
        if (request == null) return;
        // A running build finishes first, so steady chunk loading cannot keep restarting it.
        if (stale && builder == null) start();
        if (builder == null) return;

        long started = System.nanoTime();
        boolean complete = builder.advance(STRIDES_PER_TICK);
        PerformanceRegistry.shared.recordWall(PerformanceStage.NAVIGATION_DISPLAY_ROUTE, System.nanoTime() - started);
        if (!complete) return;
        shown = builder.result();
        shownFor = request;
        builder = null;
        NavigationPathRenderer.display(shown);
    }

    void geometryChanged(ClientLevel level, BlockPos pos) {
        stale |= request != null && request.level() == level && terrain.changed(pos);
    }

    void chunkChanged(ClientLevel level, ChunkPos pos) {
        stale |= request != null && request.level() == level && terrain.chunks.contains(pos);
    }

    // The last corners stay available, so a replacement path to the same target can keep them.
    void clear() {
        request = null;
        terrain = null;
        builder = null;
    }

    private void start() {
        stale = false;
        terrain = new Terrain(request.level());
        // The client is not told where other players' houses are, so it has no areas to avoid.
        var checks = new DisplayTerrain(terrain, terrain::door, request.boundary(), List.of());
        boolean sameTarget = shownFor != null && shownFor.level() == request.level() && shownFor.target().equals(request.target());
        builder = new DisplayRouteBuilder(request.path(), request.kept(), checks, sameTarget ? shown : null);
    }

    /** Client-thread view of the blocks around a route. Remembers what it read so later changes can be detected. */
    private static final class Terrain implements WorldCollisionAdapter {
        private record Cell(List<AABB> boxes, boolean hazard, boolean door) {}

        private final ClientLevel level;
        private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
        private final Set<ChunkPos> chunks = new HashSet<>();

        Terrain(ClientLevel level) { this.level = level; }

        boolean door(BlockPos pos) { return cell(pos).door(); }

        boolean changed(BlockPos pos) {
            var seen = cells.get(pos.asLong());
            return seen != null && !seen.equals(read(pos));
        }

        @Override public boolean loaded(AABB bounds) {
            boolean loaded = true;
            for (int x = (int) Math.floor(bounds.minX) >> 4; x <= (int) Math.floor(bounds.maxX) >> 4; x++) {
                for (int z = (int) Math.floor(bounds.minZ) >> 4; z <= (int) Math.floor(bounds.maxZ) >> 4; z++) {
                    chunks.add(new ChunkPos(x, z));
                    loaded &= level.hasChunk(x, z);
                }
            }
            return loaded;
        }

        @Override public List<AABB> collisions(AABB bounds) {
            var result = new ArrayList<AABB>();
            // Fences and walls reach into the cell above them.
            for (var pos : BlockPos.betweenClosed(bounds.expandTowards(0, -1, 0)))
                for (var box : cell(pos).boxes()) if (box.intersects(bounds)) result.add(box);
            return result;
        }

        @Override public boolean safeSupport(AABB bounds) {
            for (var pos : BlockPos.betweenClosed(bounds)) if (cell(pos).hazard()) return false;
            return true;
        }

        private Cell cell(BlockPos pos) {
            chunks.add(new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4));
            long key = pos.asLong();
            var known = cells.get(key);
            if (known == null) cells.put(key, known = read(pos));
            return known;
        }

        private Cell read(BlockPos pos) {
            var state = level.getBlockState(pos);
            var kind = NavigationBlockPolicy.classify(level, pos, state);
            return new Cell(ClientNavigationObstacleTracker.CollisionSample.boxes(level, pos, state),
                kind == NavigationBlockPolicy.Kind.HAZARD,
                kind == NavigationBlockPolicy.Kind.DOOR || state.is(BlockTags.WOODEN_TRAPDOORS));
        }
    }
}
