package net.methanium.veiled.map.cartography.raster;

public record TileAddress(long x, long y) implements Comparable<TileAddress> {
    public TileAddress {
        if (x < 0 || y < 0) throw new IllegalArgumentException("Invalid cartography tile address");
    }

    @Override public int compareTo(TileAddress other) {
        int row = Long.compare(y, other.y);
        return row == 0 ? Long.compare(x, other.x) : row;
    }
}
