package net.methanium.veiled.client.boundary;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.boundary.BoundaryRenderIndex.Window;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

// Wall quads keyed by the accepted plan, texture scale and visible vertical window; rebuilt during extraction, never while drawing.
final class BoundaryMeshCache {
    private static final double WINDOW_STEP = 8;
    private static final ThreadPoolExecutor WINDOW_READS = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), Thread.ofVirtual().name("veiled-boundary-window-", 0).factory());
    static final int FLOATS_PER_VERTEX = 9, FLOATS_PER_QUAD = 4 * FLOATS_PER_VERTEX;

    // Never mutated after construction. Each vertex has an origin-relative position, UV, far distance, whether it fades
    // upward from the feet, and how far its pattern has faded along the fold and how strong it is there.
    record Mesh(double originX, double originY, double originZ, float[] vertices) {
        int quads() { return vertices.length / FLOATS_PER_QUAD; }
    }

    record View(Mesh mesh, List<BoundaryCrossings.Crossing> crossings) {}

    private record Read(Window window, Future<List<BoundaryContour.Wall>> walls) {}

    private CompiledMovementPlan plan;
    private BoundaryRenderIndex index;
    private double scale;
    private BoundaryContour legacyContour;
    private Read pending;
    private Window resident;
    private List<BoundaryContour.Wall> walls = List.of();
    private double low, high;
    private BoundaryFold.Surface fold = BoundaryFold.Surface.EMPTY;
    private List<AABB> foldRegions = List.of();
    private BitSet foldSides = new BitSet();
    private ClientLevel level;
    private Mesh mesh;

    // The window follows the body so an unbounded wall stays finite; UVs stay anchored to world coordinates.
    View view(CompiledMovementPlan plan, BoundaryRenderIndex index, double worldUnitsPerRepeat, AABB body, double extent,
            ClientLevel level, double foldExtent, List<BoundaryCrossings.Segment> line, boolean ring, Vec3 camera) {
        if (BoundaryGeometryContract.V2.equals(plan.contract()) && index == null) return null;
        if (level != this.level || plan != this.plan || index != this.index || worldUnitsPerRepeat != scale) {
            clear();
            this.level = level;
            this.plan = plan;
            this.index = index;
            scale = worldUnitsPerRepeat;
            if (index == null) legacyContour = BoundaryContour.of(plan, scale);
        }
        double minY = index == null ? legacyContour.minY() : index.minY();
        double maxY = index == null ? legacyContour.maxY() : index.maxY();
        double low = Math.max(minY, snapDown(body.minY - extent));
        double high = Math.min(maxY, snapUp(body.maxY + extent));
        if (!(low < high)) return null;

        double x, z;
        if (index != null) {
            var visible = new Window(body.minX - extent, body.minZ - extent, body.maxX + extent, body.maxZ + extent);
            updateWindow(index, visible, worldUnitsPerRepeat);
            if (resident == null || !resident.overlaps(visible) || walls.isEmpty()) return null;
            x = resident.minX();
            z = resident.minZ();
        } else {
            walls = legacyContour.walls();
            if (walls.isEmpty()) return null;
            x = walls.getFirst().ax();
            z = walls.getFirst().az();
        }
        boolean moved = mesh == null || low != this.low || high != this.high;
        var crossings = BoundaryCrossings.find(walls, line, low, high, ring);
        var regions = foldRegions(body, foldExtent, crossings);
        var sides = foldSides(walls, regions, camera);
        // Doors and other changed blocks move the fold with them.
        if (moved || !regions.equals(foldRegions) || !sides.equals(foldSides) || !fold.matches(level)) {
            double originX = Math.floor(x), originZ = Math.floor(z);
            fold = BoundaryFold.build(level, walls, sides, regions, low, high, worldUnitsPerRepeat, originX, low, originZ);
            foldRegions = regions;
            foldSides = sides;
            mesh = new Mesh(originX, low, originZ, fold.vertices());
        }
        this.low = low;
        this.high = high;
        return mesh.quads() == 0 ? null : new View(mesh, crossings);
    }

    // Whole blocks, so the fold is rebuilt only when the player or a crossing enters another block.
    private static List<AABB> foldRegions(AABB body, double extent, List<BoundaryCrossings.Crossing> crossings) {
        var regions = new ArrayList<AABB>();
        regions.add(blocks(body.inflate(extent)));
        for (var crossing : crossings) regions.add(blocks(AABB.ofSize(crossing.point(), 5, 8, 5)));
        return List.copyOf(regions);
    }

    // Walls fold toward the camera. Those without a fold keep a clear bit, so passing them rebuilds nothing.
    private static BitSet foldSides(List<BoundaryContour.Wall> walls, List<AABB> regions, Vec3 camera) {
        var sides = new BitSet(walls.size());
        for (int i = 0; i < walls.size(); i++) {
            var wall = walls.get(i);
            double side = (wall.bx() - wall.ax()) * (camera.z - wall.az()) - (wall.bz() - wall.az()) * (camera.x - wall.ax());
            if (side <= 0) continue;
            for (var region : regions) {
                if (Math.max(wall.ax(), wall.bx()) < region.minX - 1 || Math.min(wall.ax(), wall.bx()) > region.maxX + 2
                    || Math.max(wall.az(), wall.bz()) < region.minZ - 1 || Math.min(wall.az(), wall.bz()) > region.maxZ + 2) continue;
                sides.set(i);
                break;
            }
        }
        return sides;
    }

    private static AABB blocks(AABB box) {
        return new AABB(Math.floor(box.minX), Math.floor(box.minY), Math.floor(box.minZ),
            Math.floor(box.maxX), Math.floor(box.maxY), Math.floor(box.maxZ));
    }

    private void updateWindow(BoundaryRenderIndex index, Window visible, double scale) {
        if (pending != null && !pending.window().overlaps(visible)) cancelRead();
        if (pending != null && pending.walls().isDone()) {
            try {
                walls = pending.walls().get();
                resident = pending.window();
                mesh = null;
            } catch (ExecutionException failure) {
                Veiled.LOGGER.error("Could not read boundary render window", failure.getCause());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                pending = null;
            }
        }
        if (pending == null && (resident == null || !resident.covers(visible))) {
            var window = new Window(snapDown(visible.minX()), snapDown(visible.minZ()), snapUp(visible.maxX()), snapUp(visible.maxZ()));
            try {
                pending = new Read(window, WINDOW_READS.submit(() -> index.read(window, scale)));
            } catch (RejectedExecutionException ignored) {
                // A retiring read can still occupy the worker. The next frame can retry.
            }
        }
    }

    void clear() {
        cancelRead();
        level = null;
        plan = null;
        index = null;
        legacyContour = null;
        resident = null;
        walls = List.of();
        fold = BoundaryFold.Surface.EMPTY;
        foldRegions = List.of();
        foldSides = new BitSet();
        mesh = null;
    }

    private void cancelRead() {
        if (pending == null) return;
        pending.walls().cancel(true);
        WINDOW_READS.purge();
        pending = null;
    }

    private static double snapDown(double value) { return Math.floor(value / WINDOW_STEP) * WINDOW_STEP; }

    private static double snapUp(double value) { return Math.ceil(value / WINDOW_STEP) * WINDOW_STEP; }
}
