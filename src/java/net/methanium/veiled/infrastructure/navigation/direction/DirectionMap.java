package net.methanium.veiled.infrastructure.navigation.direction;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** The next step towards one destination for every spot whose region has arrived. */
public final class DirectionMap {
    private final Long2ObjectOpenHashMap<byte[]> regions = new Long2ObjectOpenHashMap<>();

    public void put(long region, byte[] directions) { regions.put(region, directions); }

    public boolean loaded(long region) { return regions.containsKey(region); }

    /** The stored code, or {@link DirectionSearch#UNREACHABLE} for a spot outside the stored data. */
    byte at(WalkField.Spot spot) {
        var directions = regions.get(spot.region());
        return directions == null || spot.index() >= directions.length ? DirectionSearch.UNREACHABLE : directions[spot.index()];
    }

    public boolean leads(WalkField.Spot spot) { return at(spot) != DirectionSearch.UNREACHABLE; }
}
