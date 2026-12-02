package net.methanium.veiled.infrastructure.acoustic.geometry;

public record AcousticBounds(int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
    public AcousticBounds {
        if (maxX < minX || maxY < minY || maxZ < minZ) throw new IllegalArgumentException("Invalid acoustic bounds");
    }

    public static AcousticBounds from(AcousticGrid grid) {
        return new AcousticBounds(grid.minX(), grid.minX() + (grid.sizeX() - 1),
            grid.minY(), grid.minY() + (grid.sizeY() - 1), grid.minZ(), grid.minZ() + (grid.sizeZ() - 1));
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public int denseCellCount() {
        long sizeX = (long) maxX - minX + 1;
        long sizeY = (long) maxY - minY + 1;
        long sizeZ = (long) maxZ - minZ + 1;
        long count = Math.multiplyExact(Math.multiplyExact(sizeX, sizeY), sizeZ);
        if (count > AcousticTopologyCodec.MAX_CELLS) throw new IllegalArgumentException("Acoustic bounds exceed the dense format cell limit");
        return (int) count;
    }

    public int xAt(int index) { return minX + index % (maxX - minX + 1); }
    public int zAt(int index) { return minZ + index / (maxX - minX + 1) % (maxZ - minZ + 1); }
    public int yAt(int index) { return minY + index / ((maxX - minX + 1) * (maxZ - minZ + 1)); }
}
