package net.methanium.veiled.client.boundary;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The part of a boundary that lies on the terrain it touches. Each wall's pattern continues over the block faces it
 * meets, and a glow marks the crease. Built from block shapes, so every transparency path draws the same geometry.
 */
final class BoundaryFold {
    // Blocks the pattern runs along a surface, and blocks the crease glow rises on the wall. The shader repeats both.
    static final double WIDTH = 1, CREASE = .35;
    static final int CREASE_FLAG = 2, FOLD_FLAG = 4;
    private static final Direction[] FACES = Direction.values();
    private static final int MAX_QUADS = 16_384;
    // Keeps faces above the block surface they cover.
    private static final double LIFT = .004;
    private static final double PROBE = .02, EPSILON = 1e-6;
    // Faces nearly parallel to a wall have no crease to fold at.
    private static final double MIN_FACING = .2;

    record Surface(float[] vertices, Long2ObjectOpenHashMap<BlockState> states) {
        static final Surface EMPTY = new Surface(new float[0], new Long2ObjectOpenHashMap<>());

        boolean matches(BlockGetter level) {
            var at = new BlockPos.MutableBlockPos();
            var entries = states.long2ObjectEntrySet().fastIterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                if (level.getBlockState(at.set(entry.getLongKey())) != entry.getValue()) return false;
            }
            return true;
        }
    }

    private record Corner(long x, long z) {
        static Corner of(double x, double z) { return new Corner(Math.round(x * 1e4), Math.round(z * 1e4)); }
    }

    /** Keeps points where the dot product with the normal is at least {@code offset}. */
    private record Plane(double x, double y, double z, double offset) {
        double distance(Vec3 point) { return x * point.x + y * point.y + z * point.z - offset; }
    }

    private final BlockGetter level;
    private final double originX, originY, originZ, low, high, scale;
    private final Long2ObjectOpenHashMap<List<AABB>> shapes = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<BlockState> states = new Long2ObjectOpenHashMap<>();
    private final FloatArrayList vertices = new FloatArrayList();

    private BoundaryContour.Wall wall;
    private double length, tangentX, tangentZ;
    private Plane start, end;

    private BoundaryFold(BlockGetter level, double originX, double originY, double originZ, double low, double high, double scale) {
        this.level = level;
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        this.low = low;
        this.high = high;
        this.scale = scale;
    }

    /** Vertices use the layout of {@link BoundaryMeshCache}, relative to the given origin. Only blocks in the regions are folded onto. */
    static Surface build(BlockGetter level, List<BoundaryContour.Wall> walls, List<AABB> regions, double low, double high,
            double scale, double originX, double originY, double originZ) {
        var fold = new BoundaryFold(level, originX, originY, originZ, low, high, scale);
        var starts = new HashMap<Corner, BoundaryContour.Wall>();
        var ends = new HashMap<Corner, BoundaryContour.Wall>();
        for (var wall : walls) {
            starts.put(Corner.of(wall.ax(), wall.az()), wall);
            ends.put(Corner.of(wall.bx(), wall.bz()), wall);
        }
        for (var wall : walls) {
            if (fold.vertices.size() >= MAX_QUADS * BoundaryMeshCache.FLOATS_PER_QUAD) break;
            if (fold.enter(wall, ends.get(Corner.of(wall.ax(), wall.az())), starts.get(Corner.of(wall.bx(), wall.bz()))))
                fold.foldOnto(regions);
        }
        return new Surface(fold.vertices.toFloatArray(), fold.states);
    }

    private boolean enter(BoundaryContour.Wall wall, BoundaryContour.Wall before, BoundaryContour.Wall after) {
        this.wall = wall;
        length = Math.hypot(wall.bx() - wall.ax(), wall.bz() - wall.az());
        if (length < EPSILON) return false;
        tangentX = (wall.bx() - wall.ax()) / length;
        tangentZ = (wall.bz() - wall.az()) / length;
        // Neighboring folds meet on the line that halves their corner.
        start = miter(wall.ax(), wall.az(), before, 1);
        end = miter(wall.bx(), wall.bz(), after, -1);
        return true;
    }

    private Plane miter(double x, double z, BoundaryContour.Wall neighbor, int side) {
        double nx = tangentX, nz = tangentZ;
        if (neighbor != null) {
            double dx = neighbor.bx() - neighbor.ax(), dz = neighbor.bz() - neighbor.az();
            double size = Math.hypot(dx, dz);
            double sumX = tangentX + dx / size, sumZ = tangentZ + dz / size;
            double sum = Math.hypot(sumX, sumZ);
            if (sum > .05) {
                nx = sumX / sum;
                nz = sumZ / sum;
            }
        }
        return new Plane(side * nx, 0, side * nz, side * (nx * x + nz * z));
    }

    private void foldOnto(List<AABB> regions) {
        var at = new BlockPos.MutableBlockPos();
        for (int i = 0; i < regions.size(); i++) {
            var region = regions.get(i);
            int minX = (int) Math.floor(Math.max(region.minX, Math.min(wall.ax(), wall.bx()) - WIDTH));
            int maxX = (int) Math.floor(Math.min(region.maxX, Math.max(wall.ax(), wall.bx()) + WIDTH));
            int minZ = (int) Math.floor(Math.max(region.minZ, Math.min(wall.az(), wall.bz()) - WIDTH));
            int maxZ = (int) Math.floor(Math.min(region.maxZ, Math.max(wall.az(), wall.bz()) + WIDTH));
            int minY = (int) Math.floor(Math.max(region.minY, low - 1)), maxY = (int) Math.floor(Math.min(region.maxY, high + 1));
            for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
                // Half a block's diagonal beyond the fold.
                if (Math.abs(side(x + .5, z + .5)) > WIDTH + .71) continue;
                for (int y = minY; y <= maxY; y++) {
                    if (covered(regions, i, x, y, z)) continue;
                    for (var box : shape(at.set(x, y, z))) for (var face : FACES) {
                        if (vertices.size() >= MAX_QUADS * BoundaryMeshCache.FLOATS_PER_QUAD) return;
                        fold(box, face);
                    }
                }
            }
        }
    }

    private static boolean covered(List<AABB> regions, int before, int x, int y, int z) {
        for (int i = 0; i < before; i++) {
            var region = regions.get(i);
            if (x >= Math.floor(region.minX) && x <= Math.floor(region.maxX) && y >= Math.floor(region.minY)
                && y <= Math.floor(region.maxY) && z >= Math.floor(region.minZ) && z <= Math.floor(region.maxZ)) return true;
        }
        return false;
    }

    private void fold(AABB box, Direction face) {
        var normal = face.getUnitVec3();
        boolean flat = face.getAxis() == Direction.Axis.Y;
        double facing = flat ? 1 : Math.abs(normal.x * tangentX + normal.z * tangentZ);
        if (facing < MIN_FACING) return;

        var polygon = face(box, face);
        if (flat && (polygon.getFirst().y < low || polygon.getFirst().y > high)) return;
        crease(box, face);

        polygon = clip(clip(polygon, start), end);
        if (!flat) polygon = clip(clip(polygon, new Plane(0, 1, 0, low)), new Plane(0, -1, 0, -high));
        for (int side = -1; side <= 1; side += 2) {
            double nx = -tangentZ * side, nz = tangentX * side;
            double offset = nx * wall.ax() + nz * wall.az();
            var patch = clip(clip(polygon, new Plane(nx, 0, nz, offset)), new Plane(-nx, 0, -nz, -offset - WIDTH));
            if (patch.size() < 3) continue;

            var center = Vec3.ZERO;
            for (var point : patch) center = center.add(point.scale(1.0 / patch.size()));
            if (solid(center.add(normal.scale(PROBE)))) continue;
            // The face has to reach the wall, or the boundary would jump onto surfaces it never touches.
            double distance = nx * center.x + nz * center.z - offset;
            Vec3 contact;
            if (flat) contact = center.subtract(nx * distance, 0, nz * distance);
            else {
                var along = new Vec3(-normal.z, 0, normal.x);
                contact = center.subtract(along.scale(distance / (along.x * nx + along.z * nz)));
            }
            // At a block-aligned ledge, sample the side that owns the patch.
            contact = contact.lerp(center, EPSILON);
            if (solid(contact.add(normal.scale(PROBE))) || !solid(contact.subtract(normal.scale(PROBE)))) continue;
            emit(patch, normal, nx, nz, offset, facing);
        }
    }

    /** Draws the glow on the wall where it meets this face, and rounds it off where the edge of a block ends the crease. */
    private void crease(AABB box, Direction face) {
        var normal = face.getUnitVec3();
        if (face.getAxis() == Direction.Axis.Y) {
            double from = 0, to = length;
            boolean sharedEdge = false;
            for (var axis : new double[][] {{wall.ax(), tangentX, box.minX, box.maxX}, {wall.az(), tangentZ, box.minZ, box.maxZ}}) {
                if (Math.abs(axis[1]) < EPSILON) {
                    if (axis[0] < axis[2] || axis[0] > axis[3]) return;
                    sharedEdge |= axis[0] == axis[3];
                    continue;
                }
                double first = (axis[2] - axis[0]) / axis[1], second = (axis[3] - axis[0]) / axis[1];
                from = Math.max(from, Math.min(first, second));
                to = Math.min(to, Math.max(first, second));
            }
            if (to - from < EPSILON) return;
            double y = normal.y > 0 ? box.maxY : box.minY;
            double middle = (from + to) / 2;
            if (solid(at(middle, y + normal.y * PROBE))) return;
            // The neighboring face owns a shared edge when it has solid terrain at the same height.
            if (sharedEdge && solid(at(middle, y - normal.y * PROBE))) return;
            double top = y + normal.y * CREASE;
            crease(from, y, 0, 0, to, y, 0, 0, to, top, 0, 1, from, top, 0, 1);
            if (from > EPSILON && corner(from - PROBE, y, sharedEdge)) {
                double out = from - CREASE;
                crease(out, y, 1, 0, from, y, 0, 0, from, top, 0, 1, out, top, 1, 1);
            }
            if (to < length - EPSILON && corner(to + PROBE, y, sharedEdge)) {
                double out = to + CREASE;
                crease(to, y, 0, 0, out, y, 1, 0, out, top, 1, 1, to, top, 0, 1);
            }
            return;
        }

        boolean alongX = face.getAxis() == Direction.Axis.X;
        double plane = alongX ? normal.x > 0 ? box.maxX : box.minX : normal.z > 0 ? box.maxZ : box.minZ;
        double s = alongX ? (plane - wall.ax()) / tangentX : (plane - wall.az()) / tangentZ;
        if (s < 0 || s >= length) return;
        double across = alongX ? wall.az() + tangentZ * s : wall.ax() + tangentX * s;
        if (across < (alongX ? box.minZ : box.minX) || across >= (alongX ? box.maxZ : box.maxX)) return;
        double bottom = Math.max(low, box.minY), top = Math.min(high, box.maxY);
        double out = Math.signum(normal.x * tangentX + normal.z * tangentZ);
        if (bottom >= top || solid(at(s + out * PROBE, (bottom + top) / 2))) return;
        double far = s + out * CREASE;
        crease(s, bottom, 0, 0, far, bottom, 1, 0, far, top, 1, 0, s, top, 0, 0);
    }

    private boolean corner(double s, double y, boolean sharedEdge) {
        var point = at(s, y);
        if (sharedEdge) point = point.subtract(Math.abs(tangentX) < EPSILON ? EPSILON : 0, 0,
            Math.abs(tangentZ) < EPSILON ? EPSILON : 0);
        return !solid(point.add(0, PROBE, 0)) && !solid(point.subtract(0, PROBE, 0));
    }

    private Vec3 at(double s, double y) { return new Vec3(wall.ax() + tangentX * s, y, wall.az() + tangentZ * s); }

    /** Four corners as distance along the wall, height, and offset from the crease in crease widths. */
    private void crease(double... corners) {
        for (int i = 0; i < corners.length; i += 4)
            vertex(at(corners[i], corners[i + 1]), 0, 0, CREASE_FLAG, corners[i + 2], corners[i + 3]);
    }

    private void emit(List<Vec3> patch, Vec3 normal, double nx, double nz, double offset, double facing) {
        double turn = normal.x * tangentX + normal.z * tangentZ;
        double repeats = (wall.u1() - wall.u0()) / length;
        // A convex polygon as quads; the last one repeats its final corner when a triangle is left over.
        for (int i = 1; i < patch.size() - 1; i += 2)
            for (int corner : new int[] {0, i, i + 1, Math.min(i + 2, patch.size() - 1)}) {
                var point = patch.get(corner);
                double distance = Math.max(0, nx * point.x + nz * point.z - offset);
                double s = (point.x - wall.ax()) * tangentX + (point.z - wall.az()) * tangentZ;
                // Unrolls the wall's pattern over the crease, so its streaks continue on the surface.
                vertex(point.add(normal.scale(LIFT)), wall.u0() + (s - turn * distance) * repeats,
                    (point.y - normal.y * distance) / scale, FOLD_FLAG, distance / WIDTH, facing);
            }
    }

    private void vertex(Vec3 point, double u, double v, int flags, double first, double second) {
        vertices.add((float) (point.x - originX));
        vertices.add((float) (point.y - originY));
        vertices.add((float) (point.z - originZ));
        vertices.add((float) u);
        vertices.add((float) v);
        vertices.add(wall.farDistance());
        vertices.add(flags | (wall.heightFade() > 0 ? 1 : 0));
        vertices.add((float) first);
        vertices.add((float) second);
    }

    private double side(double x, double z) { return (z - wall.az()) * tangentX - (x - wall.ax()) * tangentZ; }

    private boolean solid(Vec3 point) {
        for (var box : shape(BlockPos.containing(point))) if (box.contains(point)) return true;
        return false;
    }

    // Blocks without collision, such as plants, neither catch the fold nor hide it.
    private List<AABB> shape(BlockPos position) {
        long key = position.asLong();
        var shape = shapes.get(key);
        if (shape != null) return shape;
        var state = level.getBlockState(position);
        states.put(key, state);
        if (state.getBlock().hasDynamicShape()) {
            for (var face : FACES) {
                var neighbor = position.relative(face);
                states.put(neighbor.asLong(), level.getBlockState(neighbor));
            }
        }
        if (state.isAir() || state.getCollisionShape(level, position).isEmpty()) shape = List.of();
        else {
            shape = new ArrayList<>();
            for (var box : state.getShape(level, position).toAabbs()) shape.add(box.move(position));
        }
        shapes.put(key, shape);
        return shape;
    }

    private static List<Vec3> face(AABB box, Direction face) {
        return switch (face) {
            case UP, DOWN -> {
                double y = face == Direction.UP ? box.maxY : box.minY;
                yield List.of(new Vec3(box.minX, y, box.minZ), new Vec3(box.maxX, y, box.minZ),
                    new Vec3(box.maxX, y, box.maxZ), new Vec3(box.minX, y, box.maxZ));
            }
            case EAST, WEST -> {
                double x = face == Direction.EAST ? box.maxX : box.minX;
                yield List.of(new Vec3(x, box.minY, box.minZ), new Vec3(x, box.minY, box.maxZ),
                    new Vec3(x, box.maxY, box.maxZ), new Vec3(x, box.maxY, box.minZ));
            }
            case NORTH, SOUTH -> {
                double z = face == Direction.SOUTH ? box.maxZ : box.minZ;
                yield List.of(new Vec3(box.minX, box.minY, z), new Vec3(box.maxX, box.minY, z),
                    new Vec3(box.maxX, box.maxY, z), new Vec3(box.minX, box.maxY, z));
            }
        };
    }

    private static List<Vec3> clip(List<Vec3> polygon, Plane plane) {
        int inside = 0;
        for (var point : polygon) if (plane.distance(point) >= 0) inside++;
        if (inside == 0) return List.of();
        if (inside == polygon.size()) return polygon;
        var kept = new ArrayList<Vec3>(polygon.size() + 1);
        for (int i = 0; i < polygon.size(); i++) {
            var a = polygon.get(i);
            var b = polygon.get((i + 1) % polygon.size());
            double first = plane.distance(a), second = plane.distance(b);
            if (first >= -EPSILON) kept.add(a);
            if (first > EPSILON && second < -EPSILON || first < -EPSILON && second > EPSILON) kept.add(a.lerp(b, first / (first - second)));
        }
        return kept;
    }
}
