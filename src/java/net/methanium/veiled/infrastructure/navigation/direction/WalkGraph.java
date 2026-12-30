package net.methanium.veiled.infrastructure.navigation.direction;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.NavigationMovementProfile;
import net.minecraft.world.phys.Vec3;

/** Walkable spots of one map and their directed connections. Spots of a region are consecutive. */
public final class WalkGraph {
    /** Cost units per block. Integer costs keep ties, and therefore hashes, reproducible. */
    public static final int COST_SCALE = 1024;
    public static final int HEIGHT_SCALE = 4096;
    public static final int REGION_BLOCKS = 64;
    static final int STEP_HEIGHT = (int) (NavigationMovementProfile.WALK_HEIGHT_LIMIT * HEIGHT_SCALE);
    static final int REGION_CELLS = REGION_BLOCKS * 2;
    /** Steps to the eight neighboring columns. Their index doubles as the direction code. */
    static final int[][] STEPS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    public static final int STEP_COUNT = STEPS.length;

    final int[] cellX, cellZ, heights;
    final boolean[] ladders;
    final int[] firstArc, targets, lengths;
    final byte[] traversals, codes;
    private final Long2IntOpenHashMap columns;

    WalkGraph(int[] cellX, int[] cellZ, int[] heights, boolean[] ladders,
            int[] firstArc, int[] targets, int[] lengths, byte[] traversals, byte[] codes) {
        this.cellX = cellX;
        this.cellZ = cellZ;
        this.heights = heights;
        this.ladders = ladders;
        this.firstArc = firstArc;
        this.targets = targets;
        this.lengths = lengths;
        this.traversals = traversals;
        this.codes = codes;
        columns = columns(cellX, cellZ);
    }

    static Long2IntOpenHashMap columns(int[] cellX, int[] cellZ) {
        var result = new Long2IntOpenHashMap();
        result.defaultReturnValue(-1);
        for (int spot = 0; spot < cellX.length; spot++) result.putIfAbsent(columnKey(cellX[spot], cellZ[spot]), spot);
        return result;
    }

    static long columnKey(int x, int z) { return (long) x << 32 | z & 0xffffffffL; }

    public static double stepLength(int step) { return Math.hypot(STEPS[step][0], STEPS[step][1]) / 2; }

    public int size() { return cellX.length; }
    public int arcs() { return targets.length; }

    /** The lowest spot of a column, or -1. The others follow it. */
    int firstAt(int x, int z) { return columns.get(columnKey(x, z)); }

    static int neighbor(Long2IntOpenHashMap columns, int[] cellX, int[] cellZ, int[] heights, boolean[] ladders, int spot, int step) {
        int x = cellX[spot] + STEPS[step][0], z = cellZ[spot] + STEPS[step][1];
        int closest = -1, difference = STEP_HEIGHT + 1;
        for (int other = columns.get(columnKey(x, z)); other >= 0 && other < cellX.length && cellX[other] == x && cellZ[other] == z; other++) {
            int height = Math.abs(heights[other] - heights[spot]);
            if (ladders[other] || height >= difference) continue;
            closest = other;
            difference = height;
        }
        return closest;
    }

    long region(int spot) {
        return columnKey(Math.floorDiv(cellX[spot], REGION_CELLS), Math.floorDiv(cellZ[spot], REGION_CELLS));
    }

    public Vec3 position(int spot) {
        return new Vec3(cellX[spot] / 2.0, heights[spot] / (double) HEIGHT_SCALE, cellZ[spot] / 2.0);
    }

    public TraversalType traversal(int arc) { return TraversalType.fromId(traversals[arc]); }
}
