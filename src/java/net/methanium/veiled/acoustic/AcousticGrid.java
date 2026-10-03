package net.methanium.veiled.acoustic;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class AcousticGrid {
    private final int minX, minY, minZ;
    private final int sizeX, sizeY, sizeZ;
    private final byte[] cells;
    private boolean sealed;

    public AcousticGrid(int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        if (maxX < minX || maxY < minY || maxZ < minZ) throw new IllegalArgumentException("Invalid acoustic grid bounds");
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        sizeX = Math.addExact(Math.subtractExact(maxX, minX), 1);
        sizeY = Math.addExact(Math.subtractExact(maxY, minY), 1);
        sizeZ = Math.addExact(Math.subtractExact(maxZ, minZ), 1);
        cells = new byte[Math.multiplyExact(Math.multiplyExact(sizeX, sizeY), sizeZ)];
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
    byte[] copyEncodedCells() { return cells.clone(); }

    static AcousticGrid fromEncoded(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ, byte[] cells) {
        AcousticGrid grid = new AcousticGrid(minX, Math.addExact(minX, sizeX - 1),
            minY, Math.addExact(minY, sizeY - 1), minZ, Math.addExact(minZ, sizeZ - 1));
        if (grid.cellCount() != cells.length) throw new IllegalArgumentException("Acoustic cell count does not match bounds");
        for (byte cell : cells) if (cell < 0 || cell > 4) throw new IllegalArgumentException("Invalid acoustic cell encoding");
        System.arraycopy(cells, 0, grid.cells, 0, cells.length);
        grid.seal();
        return grid;
    }
}
