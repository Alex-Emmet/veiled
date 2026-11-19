package net.methanium.veiled.map.cartography.raster;

import java.util.*;

/** Two-level immutable index. An edit copies the root and only touched tile rows. */
final class PixelTileStore extends AbstractList<PixelTile> {
    private final PixelTile[][] rows;
    private final int size;

    PixelTileStore(List<PixelTile> tiles) {
        rows = new PixelTile[256][];
        for (var tile : tiles) {
            int x = tile.tileX(), y = tile.tileY();
            if (rows[y] == null) rows[y] = new PixelTile[256];
            if (rows[y][x] != null) throw new IllegalArgumentException("Duplicate pixel tile");
            rows[y][x] = tile;
        }
        size = tiles.size();
    }
    private PixelTileStore(PixelTile[][] rows, int size) { this.rows = rows; this.size = size; }
    PixelTile tile(int x, int y) { return x < 0 || x > 255 || y < 0 || y > 255 || rows[y] == null ? null : rows[y][x]; }
    PixelTileStore patch(Map<Integer, PixelTile> changes) {
        if (changes.isEmpty()) return this;
        var next = rows.clone(); var copied = new BitSet(256); int count = size;
        for (var change : changes.entrySet()) {
            int x = change.getKey() % 256, y = change.getKey() / 256;
            if (!copied.get(y)) { next[y] = rows[y] == null ? new PixelTile[256] : rows[y].clone(); copied.set(y); }
            if (next[y][x] != null) count--;
            next[y][x] = change.getValue();
            if (next[y][x] != null) count++;
        }
        for (int y = copied.nextSetBit(0); y >= 0; y = copied.nextSetBit(y + 1))
            if (Arrays.stream(next[y]).allMatch(Objects::isNull)) next[y] = null;
        return new PixelTileStore(next, count);
    }
    List<PixelTile> difference(PixelTileStore previous) {
        var changes = new ArrayList<PixelTile>();
        for (int y = 0; y < rows.length; y++) {
            if (rows[y] == previous.rows[y]) continue;
            for (int x = 0; x < 256; x++) {
                var current = tile(x, y); var old = previous.tile(x, y);
                if (!Objects.equals(current, old)) changes.add(current == null ? PixelTile.encode(x, y, new int[PixelTile.CELLS]) : current);
            }
        }
        return changes;
    }
    @Override public boolean equals(Object other) {
        if (!(other instanceof PixelTileStore store)) return super.equals(other);
        if (size != store.size) return false;
        for (int y = 0; y < rows.length; y++) if (!Arrays.equals(rows[y], store.rows[y])) return false;
        return true;
    }
    @Override public int size() { return size; }
    @Override public PixelTile get(int index) {
        Objects.checkIndex(index, size);
        for (var row : rows) if (row != null) for (var tile : row) if (tile != null && index-- == 0) return tile;
        throw new IndexOutOfBoundsException();
    }
    @Override public Iterator<PixelTile> iterator() {
        return Arrays.stream(rows).filter(Objects::nonNull).flatMap(Arrays::stream).filter(Objects::nonNull).iterator();
    }
}
