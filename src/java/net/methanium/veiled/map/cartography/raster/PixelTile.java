package net.methanium.veiled.map.cartography.raster;

import net.methanium.veiled.map.cartography.validation.*;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** Immutable 32 by 32 tile, encoded as unsigned-short run lengths and ARGB ints. */
public record PixelTile(int tileX, int tileY, byte[] pixels) {
    public static final int SIZE = 32;
    public static final int CELLS = SIZE * SIZE;

    public PixelTile {
        if (tileX < 0 || tileY < 0 || tileX >= CartographyLimits.PAGE_DIMENSION / SIZE
                || tileY >= CartographyLimits.PAGE_DIMENSION / SIZE || pixels.length < 6
                || pixels.length > CELLS * 6 || pixels.length % 6 != 0)
            throw new IllegalArgumentException("Invalid pixel tile");
        pixels = pixels.clone();
        var buffer = ByteBuffer.wrap(pixels);
        int count = 0;
        while (buffer.hasRemaining()) {
            int run = Short.toUnsignedInt(buffer.getShort()), color = buffer.getInt();
            if (run == 0 || color != 0 && color >>> 24 != 255) throw new IllegalArgumentException("Invalid pixel run");
            count += run;
        }
        if (count != CELLS) throw new IllegalArgumentException("Invalid tile cell count");
    }

    @Override public byte[] pixels() { return pixels.clone(); }
    public int encodedBytes() { return pixels.length; }
    public TileAddress address() { return new TileAddress(tileX, tileY); }
    @Override public boolean equals(Object other) {
        return other instanceof PixelTile tile && tileX == tile.tileX && tileY == tile.tileY && Arrays.equals(pixels, tile.pixels);
    }
    @Override public int hashCode() { return 31 * (31 * tileX + tileY) + Arrays.hashCode(pixels); }

    public int[] decode() {
        int[] cells = new int[CELLS];
        var buffer = ByteBuffer.wrap(pixels);
        int offset = 0;
        while (buffer.hasRemaining()) {
            int length = Short.toUnsignedInt(buffer.getShort()), color = buffer.getInt();
            Arrays.fill(cells, offset, offset + length, color); offset += length;
        }
        return cells;
    }

    public static PixelTile encode(int x, int y, int[] cells) {
        if (cells.length != CELLS) throw new IllegalArgumentException("Invalid tile size");
        var buffer = ByteBuffer.allocate(CELLS * 6);
        for (int start = 0; start < cells.length;) {
            int end = start + 1;
            while (end < cells.length && cells[end] == cells[start]) end++;
            buffer.putShort((short) (end - start)).putInt(cells[start]); start = end;
        }
        return new PixelTile(x, y, Arrays.copyOf(buffer.array(), buffer.position()));
    }
}
