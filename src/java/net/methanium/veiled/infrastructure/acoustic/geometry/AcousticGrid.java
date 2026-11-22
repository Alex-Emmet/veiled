package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class AcousticGrid {
    private final int minX, minY, minZ;
    private final int sizeX, sizeY, sizeZ;
    private final byte[] cells;
    private boolean sealed;

    public AcousticGrid(int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        this(minX, maxX, minY, maxY, minZ, maxZ, null);
    }

    private AcousticGrid(int minX, int maxX, int minY, int maxY, int minZ, int maxZ, byte[] owned) {
        if (maxX < minX || maxY < minY || maxZ < minZ) throw new IllegalArgumentException("Invalid acoustic grid bounds");
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        sizeX = Math.addExact(Math.subtractExact(maxX, minX), 1);
        sizeY = Math.addExact(Math.subtractExact(maxY, minY), 1);
        sizeZ = Math.addExact(Math.subtractExact(maxZ, minZ), 1);
        int count = Math.multiplyExact(Math.multiplyExact(sizeX, sizeY), sizeZ);
        if (owned != null && owned.length != count) throw new IllegalArgumentException("Acoustic cell count does not match bounds");
        cells = owned == null ? new byte[count] : owned;
    }

    public int minX() { return minX; }
    public int minY() { return minY; }
    public int minZ() { return minZ; }
    public int sizeX() { return sizeX; }
    public int sizeY() { return sizeY; }
    public int sizeZ() { return sizeZ; }
    public int cellCount() { return cells.length; }

    public boolean contains(int x, int y, int z) {
        return (long) x - minX >= 0 && (long) x - minX < sizeX
            && (long) y - minY >= 0 && (long) y - minY < sizeY
            && (long) z - minZ >= 0 && (long) z - minZ < sizeZ;
    }

    public int index(int x, int y, int z) {
        if (!contains(x, y, z)) return -1;
        return ((y - minY) * sizeZ + z - minZ) * sizeX + x - minX;
    }

    public int index(BlockPos pos) { return index(pos.getX(), pos.getY(), pos.getZ()); }
    public int xAt(int index) { return minX + index % sizeX; }
    public int zAt(int index) { return minZ + index / sizeX % sizeZ; }
    public int yAt(int index) { return minY + index / (sizeX * sizeZ); }

    public int neighbor(int index, Direction direction) {
        if (index < 0 || index >= cells.length) return -1;
        return index(xAt(index) + direction.getStepX(), yAt(index) + direction.getStepY(),
            zAt(index) + direction.getStepZ());
    }

    public AcousticCellType typeAt(BlockPos pos) { return typeAt(index(pos)); }
    public AcousticCellType typeAt(int index) {
        if (index < 0 || index >= cells.length) return AcousticCellType.SOLID;
        return switch (cells[index]) {
            case 0 -> AcousticCellType.SOLID;
            case 1 -> AcousticCellType.AIR;
            case 2 -> AcousticCellType.WATER;
            case 3 -> AcousticCellType.ROOM_BORDER;
            case 4 -> AcousticCellType.PORTAL;
            default -> throw new IllegalStateException("Invalid acoustic cell encoding");
        };
    }

    void set(int index, AcousticCellType type) {
        if (sealed) throw new IllegalStateException("Acoustic grid is sealed");
        if (index < 0) return;
        cells[index] = switch (type) {
            case SOLID -> 0;
            case AIR -> 1;
            case WATER -> 2;
            case ROOM_BORDER -> 3;
            case PORTAL -> 4;
        };
    }

    void seal() { sealed = true; }
    AcousticGrid mutableCopy() {
        return new AcousticGrid(minX, minX + sizeX - 1, minY, minY + sizeY - 1,
            minZ, minZ + sizeZ - 1, cells.clone());
    }
    byte[] copyEncodedCells() { return cells.clone(); }
    void writeEncodedCells(java.io.DataOutput output) throws java.io.IOException { output.write(cells); }

    static AcousticGrid fromEncoded(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, byte[] cells) {
        return fromOwnedValidated(minX, minY, minZ, sizeX, sizeY, sizeZ, cells.clone());
    }

    static AcousticGrid fromOwnedValidated(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, byte[] cells) {
        return fromOwnedValidated(minX, minY, minZ, sizeX, sizeY, sizeZ, cells, () -> {});
    }

    static AcousticGrid fromOwnedValidated(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, byte[] cells,
            Runnable checkpoint) {
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) throw new IllegalArgumentException("Invalid acoustic dimensions");
        for (int i = 0; i < cells.length; i++) {
            if ((i & 4095) == 0) checkpoint.run();
            if (cells[i] < 0 || cells[i] > 4) throw new IllegalArgumentException("Invalid acoustic cell encoding");
        }
        AcousticGrid grid = new AcousticGrid(minX, Math.addExact(minX, sizeX - 1),
            minY, Math.addExact(minY, sizeY - 1), minZ, Math.addExact(minZ, sizeZ - 1), cells);
        grid.seal();
        return grid;
    }
}
