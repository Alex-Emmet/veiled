package net.methanium.veiled.infrastructure.navigation.page;

import net.minecraft.world.phys.Vec3;

public record NavigationPageId(long value) implements Comparable<NavigationPageId> {
    public static final int BLOCKS_PER_SIDE = 4;
    private static final long SECTION_MASK = 0x3FFFFF;
    private static final int XZ_OFFSET = 1 << 23;
    private static final int Y_OFFSET = 1 << 11;

    public NavigationPageId {
        if (value < 0 || value >>> 60 != 0) throw new IllegalArgumentException("Invalid navigation page ID");
    }

    public static NavigationPageId containing(Vec3 point) {
        return at((int) Math.floor(point.x / BLOCKS_PER_SIDE), (int) Math.floor(point.y / BLOCKS_PER_SIDE),
            (int) Math.floor(point.z / BLOCKS_PER_SIDE));
    }

    public static NavigationPageId at(int x, int y, int z) {
        if (x < -XZ_OFFSET || x >= XZ_OFFSET || z < -XZ_OFFSET || z >= XZ_OFFSET || y < -Y_OFFSET || y >= Y_OFFSET)
            throw new IllegalArgumentException("Navigation page coordinate out of range");
        int sectionX = (x + XZ_OFFSET) >> 2;
        int sectionZ = (z + XZ_OFFSET) >> 2;
        int sectionY = (y + Y_OFFSET) >> 2;
        int local = (x & 3) << 4 | (z & 3) << 2 | y & 3;
        return new NavigationPageId((long) sectionX << 38 | (long) sectionZ << 16 | (long) sectionY << 6 | local);
    }

    public int x() { return (int) ((value >>> 38) * 4 + (value >>> 4 & 3)) - XZ_OFFSET; }
    public int y() { return (int) (((value >>> 6 & 0x3FF) * 4) + (value & 3)) - Y_OFFSET; }
    public int z() { return (int) (((value >>> 16 & SECTION_MASK) * 4) + (value >>> 2 & 3)) - XZ_OFFSET; }

    @Override public int compareTo(NavigationPageId other) { return Long.compare(value, other.value); }
}
