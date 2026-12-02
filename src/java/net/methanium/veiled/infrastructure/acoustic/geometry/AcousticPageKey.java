package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.minecraft.core.BlockPos;

public record AcousticPageKey(int x, int y, int z) implements Comparable<AcousticPageKey> {
    public static final int CELL_COUNT = 4096;

    public AcousticPageKey {
        if (x < -2_097_152 || x > 2_097_151 || z < -2_097_152 || z > 2_097_151 || y < -128 || y > 127)
            throw new IllegalArgumentException("Acoustic section exceeds packed block coordinates");
    }

    public static AcousticPageKey containing(BlockPos pos) {
        return new AcousticPageKey(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
    }

    public static int localCell(BlockPos pos) {
        return (pos.getY() & 15) << 8 | (pos.getZ() & 15) << 4 | (pos.getX() & 15);
    }

    public BlockPos position(int localCell) {
        if (localCell < 0 || localCell >= CELL_COUNT) throw new IndexOutOfBoundsException(localCell);
        return new BlockPos((x << 4) + (localCell & 15), (y << 4) + (localCell >> 8), (z << 4) + (localCell >> 4 & 15));
    }

    boolean intersects(AcousticBounds bounds) {
        return x >= bounds.minX() >> 4 && x <= bounds.maxX() >> 4
            && y >= bounds.minY() >> 4 && y <= bounds.maxY() >> 4
            && z >= bounds.minZ() >> 4 && z <= bounds.maxZ() >> 4;
    }

    @Override
    public int compareTo(AcousticPageKey other) {
        int order = Integer.compare(x, other.x);
        if (order == 0) order = Integer.compare(z, other.z);
        if (order == 0) order = Integer.compare(y, other.y);
        return order;
    }
    @FunctionalInterface
    public interface OrdinalComparison<E extends Exception> {
        int compare(long ordinal) throws E;
    }

    public static <E extends Exception> long findOrdinal(long count, OrdinalComparison<E> comparison) throws E {
        long low = 0;
        long high = count;
        while (low < high) {
            long middle = low + (high - low) / 2;
            int order = comparison.compare(middle);
            if (order < 0) low = middle + 1;
            else if (order > 0) high = middle;
            else return middle;
        }
        return -1;
    }
}
