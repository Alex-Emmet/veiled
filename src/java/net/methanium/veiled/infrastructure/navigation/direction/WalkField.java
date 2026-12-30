package net.methanium.veiled.infrastructure.navigation.direction;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.world.phys.Vec3;

/** The downloaded spots of a map. Regions that have not arrived yet are simply missing. */
public final class WalkField {
    // Every standing position lies this close to a sampled column.
    private static final int SEARCH_CELLS = 2;
    private static final double SEARCH_DISTANCE = 1.1;
    private static final double SEARCH_HEIGHT = 1.3;

    private final Long2ObjectOpenHashMap<SpotRegion> regions = new Long2ObjectOpenHashMap<>();

    /** A spot of a loaded region. The index is only valid inside that region. */
    public record Spot(long region, int index, int cellX, int cellZ, Vec3 position, boolean ladder, boolean house, boolean road) {}

    public record Connection(Spot target, TraversalType traversal) {}

    public void put(long region, SpotRegion spots) { regions.put(region, spots); }

    public boolean loaded(long region) { return regions.containsKey(region); }

    public static long regionAt(double x, double z) {
        return WalkGraph.columnKey(Math.floorDiv((int) Math.floor(x), WalkGraph.REGION_BLOCKS),
            Math.floorDiv((int) Math.floor(z), WalkGraph.REGION_BLOCKS));
    }

    private static long regionOf(int cellX, int cellZ) {
        return WalkGraph.columnKey(Math.floorDiv(cellX, WalkGraph.REGION_CELLS), Math.floorDiv(cellZ, WalkGraph.REGION_CELLS));
    }

    /** Spots a player at this position may already stand on, closest first. */
    public List<Spot> around(Vec3 feet) {
        int centerX = (int) Math.rint(feet.x * 2), centerZ = (int) Math.rint(feet.z * 2);
        var found = new ArrayList<Spot>();
        for (int x = centerX - SEARCH_CELLS; x <= centerX + SEARCH_CELLS; x++) for (int z = centerZ - SEARCH_CELLS; z <= centerZ + SEARCH_CELLS; z++) {
            if (Math.hypot(x / 2.0 - feet.x, z / 2.0 - feet.z) > SEARCH_DISTANCE) continue;
            column(x, z, spot -> {
                if (Math.abs(spot.position().y - feet.y) <= SEARCH_HEIGHT) found.add(spot);
            });
        }
        found.sort(Comparator.comparingDouble(spot -> spot.position().subtract(feet).horizontalDistance()
            + 2 * Math.abs(spot.position().y - feet.y)));
        return found;
    }

    public boolean house(Vec3 feet) {
        var closest = new Spot[1];
        column((int) Math.rint(feet.x * 2), (int) Math.rint(feet.z * 2), spot -> {
            if (closest[0] == null || Math.abs(spot.position().y - feet.y) < Math.abs(closest[0].position().y - feet.y)) closest[0] = spot;
        });
        return closest[0] != null && closest[0].house() && Math.abs(closest[0].position().y - feet.y) <= SEARCH_HEIGHT;
    }

    private void column(int x, int z, Consumer<Spot> visit) {
        long key = regionOf(x, z);
        var region = regions.get(key);
        if (region == null) return;
        int column = columnIndex(x, z);
        for (int index = region.firstInColumn[column]; index < region.firstInColumn[column + 1]; index++) visit.accept(spot(key, region, index, x, z));
    }

    private static int columnIndex(int x, int z) {
        return Math.floorMod(x, WalkGraph.REGION_CELLS) * WalkGraph.REGION_CELLS + Math.floorMod(z, WalkGraph.REGION_CELLS);
    }

    private static Spot spot(long key, SpotRegion region, int index, int x, int z) {
        byte flags = region.flags[index];
        return new Spot(key, index, x, z, new Vec3(x / 2.0, region.heights[index] / (double) WalkGraph.HEIGHT_SCALE, z / 2.0),
            (flags & RegionCodec.LADDER) != 0, (flags & RegionCodec.HOUSE) != 0, (flags & RegionCodec.ROAD) != 0);
    }

    /** Where a stored direction leads, or null if that region is missing or the data is damaged. */
    public Connection follow(Spot from, byte direction) {
        int code = direction & 255;
        var region = regions.get(from.region());
        if (region == null) return null;
        if (code < WalkGraph.STEP_COUNT) {
            if ((region.steps[from.index()] & 1 << code) == 0) return null;
            var target = neighbor(from, region.heights[from.index()], code);
            return target == null ? null : new Connection(target, TraversalType.WALK);
        }
        int other = region.firstOther[from.index()] + code - WalkGraph.STEP_COUNT;
        return other < region.firstOther[from.index() + 1] ? other(from, region, other) : null;
    }

    /** Every connection that starts at this spot and ends in a loaded region. */
    public void connections(Spot from, Consumer<Connection> visit) {
        var region = regions.get(from.region());
        if (region == null) return;
        int count = WalkGraph.STEP_COUNT + region.firstOther[from.index() + 1] - region.firstOther[from.index()];
        for (int code = 0; code < count; code++) {
            var connection = follow(from, (byte) code);
            if (connection != null) visit.accept(connection);
        }
    }

    private Spot neighbor(Spot from, int height, int step) {
        int x = from.cellX() + WalkGraph.STEPS[step][0], z = from.cellZ() + WalkGraph.STEPS[step][1];
        long key = regionOf(x, z);
        var region = regions.get(key);
        if (region == null) return null;
        int column = columnIndex(x, z), closest = -1, difference = WalkGraph.STEP_HEIGHT + 1;
        for (int index = region.firstInColumn[column]; index < region.firstInColumn[column + 1]; index++) {
            int distance = Math.abs(region.heights[index] - height);
            if (region.ladder(index) || distance >= difference) continue;
            closest = index;
            difference = distance;
        }
        return closest < 0 ? null : spot(key, region, closest, x, z);
    }

    private Connection other(Spot from, SpotRegion source, int other) {
        int x = from.cellX() + source.otherX[other], z = from.cellZ() + source.otherZ[other];
        long key = regionOf(x, z);
        var region = regions.get(key);
        if (region == null) return null;
        byte kind = source.otherTraversals[other];
        boolean ladder = (kind & RegionCodec.TO_LADDER) != 0;
        int height = source.heights[from.index()] + source.otherHeights[other], column = columnIndex(x, z);
        for (int index = region.firstInColumn[column]; index < region.firstInColumn[column + 1]; index++) {
            if (region.heights[index] == height && region.ladder(index) == ladder)
                return new Connection(spot(key, region, index, x, z), TraversalType.fromId(kind & ~RegionCodec.TO_LADDER));
        }
        return null;
    }
}
