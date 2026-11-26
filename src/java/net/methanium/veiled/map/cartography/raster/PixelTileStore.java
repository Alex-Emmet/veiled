package net.methanium.veiled.map.cartography.raster;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.IntUnaryOperator;
import java.util.stream.StreamSupport;

final class PixelTileStore extends AbstractList<PixelTile> {
    private static final int SIDE = 256;

    private interface Row extends Iterable<PixelTile> {
        PixelTile tile(int x);
        int size();
        PixelTile get(int index);
    }

    private record ResidentRow(PixelTile[] tiles, int size) implements Row {
        @Override
        public PixelTile tile(int x) {
            return tiles[x];
        }

        @Override
        public PixelTile get(int index) {
            for (var tile : tiles) {
                if (tile != null && index-- == 0) return tile;
            }
            throw new IndexOutOfBoundsException();
        }

        @Override
        public Iterator<PixelTile> iterator() {
            return Arrays.stream(tiles).filter(Objects::nonNull).iterator();
        }
    }

    private record IndexedRow(List<PixelTile> tiles, IntUnaryOperator keys, int y, int start, int end) implements Row {
        @Override
        public PixelTile tile(int x) {
            int key = y * SIDE + x;
            int first = start;
            int last = end - 1;
            while (first <= last) {
                int middle = (first + last) >>> 1;
                int current = keys.applyAsInt(middle);
                if (current < key) first = middle + 1;
                else if (current > key) last = middle - 1;
                else return tiles.get(middle);
            }
            return null;
        }

        @Override public int size() { return end - start; }
        @Override public PixelTile get(int index) { return tiles.get(start + index); }

        @Override
        public Iterator<PixelTile> iterator() {
            return tiles.subList(start, end).iterator();
        }
    }

    private final Row[] rows;
    private final int size;
    private final long encodedBytes;
    private final PixelLayer.DetailIndex details;

    PixelTileStore(List<PixelTile> tiles) {
        var resident = new PixelTile[SIDE][];
        var counts = new int[SIDE];
        long bytes = 0;
        for (var tile : tiles) {
            int x = tile.tileX(), y = tile.tileY();
            if (resident[y] == null) resident[y] = new PixelTile[SIDE];
            if (resident[y][x] != null) throw new IllegalArgumentException("Duplicate pixel tile");
            resident[y][x] = tile;
            counts[y]++;
            bytes += tile.encodedBytes();
        }
        rows = new Row[SIDE];
        for (int y = 0; y < SIDE; y++) {
            if (resident[y] != null) rows[y] = new ResidentRow(resident[y], counts[y]);
        }
        size = tiles.size();
        encodedBytes = bytes;
        details = null;
    }

    static PixelTileStore indexed(List<PixelTile> tiles, int[] keys, long encodedBytes) {
        if (tiles.size() != keys.length) throw new IllegalArgumentException("Cartography tile index size mismatch");
        int[] coordinates = keys.clone();
        var rows = new Row[SIDE];
        int previous = -1;
        for (int start = 0; start < coordinates.length;) {
            int y = coordinates[start] / SIDE;
            int end = start;
            do {
                int key = coordinates[end++];
                if (key <= previous || key >= SIDE * SIDE) throw new IllegalArgumentException("Invalid cartography tile index");
                previous = key;
            } while (end < coordinates.length && coordinates[end] / SIDE == y);
            rows[y] = new IndexedRow(tiles, index -> coordinates[index], y, start, end);
            start = end;
        }
        return new PixelTileStore(rows, tiles.size(), encodedBytes, null);
    }

    static PixelTileStore indexed(List<PixelTile> tiles, int[] starts, IntUnaryOperator coordinates, long encodedBytes,
            PixelLayer.DetailIndex details) {
        if (starts.length != SIDE + 1 || starts[0] != 0 || starts[SIDE] != tiles.size() || encodedBytes < 0) {
            throw new IllegalArgumentException("Invalid cartography tile index");
        }
        var rows = new Row[SIDE];
        for (int y = 0; y < SIDE; y++) {
            int start = starts[y], end = starts[y + 1];
            if (end < start || end - start > SIDE) throw new IllegalArgumentException("Invalid cartography tile row");
            if (start != end) rows[y] = new IndexedRow(tiles, coordinates, y, start, end);
        }
        return new PixelTileStore(rows, tiles.size(), encodedBytes, details);
    }

    private PixelTileStore(Row[] rows, int size, long encodedBytes, PixelLayer.DetailIndex details) {
        this.rows = rows;
        this.size = size;
        this.encodedBytes = encodedBytes;
        this.details = details;
    }

    PixelLayer.DetailIndex details() { return details; }

    boolean resident() {
        return Arrays.stream(rows).noneMatch(IndexedRow.class::isInstance);
    }

    long encodedBytes() {
        return encodedBytes;
    }

    PixelTile tile(int x, int y) {
        return x < 0 || x >= SIDE || y < 0 || y >= SIDE || rows[y] == null ? null : rows[y].tile(x);
    }

    PixelTileStore patch(Map<Integer, PixelTile> changes) {
        if (changes.isEmpty()) return this;
        var next = rows.clone();
        var copied = new BitSet(SIDE);
        var changedRows = new PixelTile[SIDE][];
        var counts = new int[SIDE];
        int count = size;
        long bytes = encodedBytes;

        for (var change : changes.entrySet()) {
            int x = change.getKey() % SIDE, y = change.getKey() / SIDE;
            if (!copied.get(y)) {
                var tiles = new PixelTile[SIDE];
                if (rows[y] != null) {
                    for (var tile : rows[y]) tiles[tile.tileX()] = tile;
                    counts[y] = rows[y].size();
                }
                changedRows[y] = tiles;
                copied.set(y);
            }

            var tiles = changedRows[y];
            if (tiles[x] != null) {
                count--;
                counts[y]--;
                bytes -= tiles[x].encodedBytes();
            }
            tiles[x] = change.getValue();
            if (tiles[x] != null) {
                count++;
                counts[y]++;
                bytes += tiles[x].encodedBytes();
            }
        }

        for (int y = copied.nextSetBit(0); y >= 0; y = copied.nextSetBit(y + 1)) {
            next[y] = counts[y] == 0 ? null : new ResidentRow(changedRows[y], counts[y]);
        }
        return new PixelTileStore(next, count, bytes, null);
    }

    List<PixelTile> difference(PixelTileStore previous) {
        var changes = new ArrayList<PixelTile>();
        for (int y = 0; y < rows.length; y++) {
            if (rows[y] == previous.rows[y]) continue;
            for (int x = 0; x < SIDE; x++) {
                var current = tile(x, y);
                var old = previous.tile(x, y);
                if (!Objects.equals(current, old)) {
                    changes.add(current == null ? PixelTile.encode(x, y, new int[PixelTile.CELLS]) : current);
                }
            }
        }
        return changes;
    }

    boolean changedTilesMatch(PixelTileStore previous, Predicate<PixelTile> valid) {
        for (int y = 0; y < rows.length; y++) {
            var row = rows[y];
            var old = previous == null ? null : previous.rows[y];
            if (row == null || row == old) continue;
            for (var tile : row) {
                if ((old == null || tile != old.tile(tile.tileX())) && !valid.test(tile)) return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof PixelTileStore store)) return super.equals(other);
        if (size != store.size || encodedBytes != store.encodedBytes) return false;
        for (int y = 0; y < rows.length; y++) {
            if (rows[y] == store.rows[y]) continue;
            if (rows[y] == null || store.rows[y] == null) return false;
            var a = rows[y].iterator();
            var b = store.rows[y].iterator();
            while (a.hasNext()) {
                if (!b.hasNext() || !a.next().equals(b.next())) return false;
            }
            if (b.hasNext()) return false;
        }
        return true;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public PixelTile get(int index) {
        Objects.checkIndex(index, size);
        for (var row : rows) {
            if (row == null) continue;
            if (index < row.size()) return row.get(index);
            index -= row.size();
        }
        throw new IndexOutOfBoundsException();
    }

    @Override
    public Iterator<PixelTile> iterator() {
        return Arrays.stream(rows).filter(Objects::nonNull)
            .flatMap(row -> StreamSupport.stream(row.spliterator(), false)).iterator();
    }
}
