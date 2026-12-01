package net.methanium.veiled.map.cartography.raster;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;

final class PixelTileStore extends AbstractList<PixelTile> {
    private static final int HISTORICAL_SIDE = 256;

    private record Backing(List<PixelTile> tiles, IntFunction<TileAddress> coordinates, boolean resident) {
        int lowerBound(TileAddress address) {
            int first = 0, end = tiles.size();
            while (first < end) {
                int middle = first + (end - first) / 2;
                if (coordinates.apply(middle).compareTo(address) < 0) first = middle + 1;
                else end = middle;
            }
            return first;
        }

        boolean matches(int index, TileAddress address) {
            return index < tiles.size() && address.equals(coordinates.apply(index));
        }

        PixelTile tile(TileAddress address) {
            int index = lowerBound(address);
            return matches(index, address) ? tiles.get(index) : null;
        }
    }

    private record Segment(int first, List<PixelTile> tiles) {}

    private final Backing backing;
    private final NavigableMap<TileAddress, PixelTile> changes;
    private final List<Segment> segments;
    private final int size;
    private final long encodedBytes;
    private final PixelLayer.DetailIndex details;

    PixelTileStore(List<PixelTile> tiles) {
        var sorted = new ArrayList<>(tiles);
        sorted.sort(java.util.Comparator.comparing(PixelTile::address));
        long bytes = 0;
        TileAddress previous = null;
        for (var tile : sorted) {
            if (tile.address().equals(previous)) throw new IllegalArgumentException("Duplicate pixel tile");
            previous = tile.address();
            bytes = Math.addExact(bytes, tile.encodedBytes());
        }
        var values = List.copyOf(sorted);
        backing = new Backing(values, index -> values.get(index).address(), true);
        changes = java.util.Collections.emptyNavigableMap();
        segments = List.of();
        size = values.size();
        encodedBytes = bytes;
        details = null;
    }

    static PixelTileStore indexed(List<PixelTile> tiles, int[] keys, long encodedBytes) {
        if (tiles.size() != keys.length) throw new IllegalArgumentException("Cartography tile index size mismatch");
        int[] coordinates = keys.clone();
        int previous = -1;
        for (int key : coordinates) {
            if (key <= previous || key >= HISTORICAL_SIDE * HISTORICAL_SIDE)
                throw new IllegalArgumentException("Invalid cartography tile index");
            previous = key;
        }
        return indexed(tiles, index -> historicalAddress(coordinates[index]), encodedBytes, null);
    }

    static PixelTileStore indexed(List<PixelTile> tiles, int[] starts, IntUnaryOperator coordinates, long encodedBytes,
            PixelLayer.DetailIndex details) {
        if (starts.length != HISTORICAL_SIDE + 1 || starts[0] != 0 || starts[HISTORICAL_SIDE] != tiles.size())
            throw new IllegalArgumentException("Invalid cartography tile index");
        for (int y = 0; y < HISTORICAL_SIDE; y++) {
            if (starts[y + 1] < starts[y] || starts[y + 1] - starts[y] > HISTORICAL_SIDE)
                throw new IllegalArgumentException("Invalid cartography tile row");
        }
        return indexed(tiles, index -> historicalAddress(coordinates.applyAsInt(index)), encodedBytes, details);
    }

    static PixelTileStore indexed(List<PixelTile> tiles, IntFunction<TileAddress> coordinates, long encodedBytes,
            PixelLayer.DetailIndex details) {
        if (encodedBytes < 0) throw new IllegalArgumentException("Invalid cartography raster size");
        return new PixelTileStore(new Backing(tiles, coordinates, false), java.util.Collections.emptyNavigableMap(),
            tiles.size(), encodedBytes, details);
    }

    private static TileAddress historicalAddress(int key) {
        if (key < 0 || key >= HISTORICAL_SIDE * HISTORICAL_SIDE)
            throw new IllegalArgumentException("Invalid cartography tile key");
        return new TileAddress(key % HISTORICAL_SIDE, key / HISTORICAL_SIDE);
    }

    private PixelTileStore(Backing backing, NavigableMap<TileAddress, PixelTile> changes, int size, long encodedBytes,
            PixelLayer.DetailIndex details) {
        this.backing = backing;
        this.changes = changes;
        this.size = size;
        this.encodedBytes = encodedBytes;
        this.details = details;
        segments = changes.isEmpty() ? List.of() : segments(backing, changes);
    }

    private static List<Segment> segments(Backing backing, NavigableMap<TileAddress, PixelTile> changes) {
        var segments = new ArrayList<Segment>();
        int from = 0, first = 0;
        for (var change : changes.entrySet()) {
            int index = backing.lowerBound(change.getKey());
            if (index > from) {
                segments.add(new Segment(first, backing.tiles().subList(from, index)));
                first += index - from;
            }
            if (change.getValue() != null) segments.add(new Segment(first++, List.of(change.getValue())));
            from = backing.matches(index, change.getKey()) ? index + 1 : index;
        }
        if (from < backing.tiles().size()) segments.add(new Segment(first, backing.tiles().subList(from, backing.tiles().size())));
        return List.copyOf(segments);
    }

    PixelLayer.DetailIndex details() { return details; }
    boolean resident() { return backing.resident() || backing.tiles().isEmpty(); }
    long encodedBytes() { return encodedBytes; }

    PixelTile tile(int x, int y) {
        return x < 0 || y < 0 ? null : tile(new TileAddress(x, y));
    }

    private PixelTile tile(TileAddress key) {
        return changes.containsKey(key) ? changes.get(key) : backing.tile(key);
    }

    PixelTileStore patch(Map<TileAddress, PixelTile> updates) {
        var next = new TreeMap<>(changes);
        int count = size;
        long bytes = encodedBytes;
        boolean changed = false;
        for (var update : updates.entrySet()) {
            var key = update.getKey();
            var value = update.getValue();
            var original = backing.tile(key);
            var prior = changes.getOrDefault(key, original);
            if (Objects.equals(prior, value)) continue;

            changed = true;
            if (prior != null) {
                count--;
                bytes -= prior.encodedBytes();
            }
            if (value != null) {
                count = Math.incrementExact(count);
                bytes = Math.addExact(bytes, value.encodedBytes());
            }
            if (Objects.equals(original, value)) next.remove(key);
            else next.put(key, value);
        }
        return changed ? new PixelTileStore(backing, next, count, bytes, null) : this;
    }

    List<PixelTile> difference(PixelTileStore previous) {
        var difference = new ArrayList<PixelTile>();
        if (backing == previous.backing) {
            for (var key : changedKeys(previous)) {
                var current = tile(key);
                appendDifference(difference, current, previous.tile(key));
            }
        } else {
            var prior = previous.iterator();
            var old = prior.hasNext() ? prior.next() : null;
            for (var current : this) {
                while (old != null && old.address().compareTo(current.address()) < 0) {
                    appendDifference(difference, null, old);
                    old = prior.hasNext() ? prior.next() : null;
                }
                boolean matched = old != null && old.address().equals(current.address());
                appendDifference(difference, current, matched ? old : null);
                if (matched) old = prior.hasNext() ? prior.next() : null;
            }
            if (old != null) {
                appendDifference(difference, null, old);
                prior.forEachRemaining(tile -> appendDifference(difference, null, tile));
            }
        }
        return difference;
    }

    private static void appendDifference(List<PixelTile> result, PixelTile current, PixelTile old) {
        if (Objects.equals(current, old)) return;
        result.add(current == null ? PixelTile.encode(old.tileX(), old.tileY(), new int[PixelTile.CELLS]) : current);
    }

    boolean changedTilesMatch(PixelTileStore previous, Predicate<PixelTile> valid) {
        if (previous != null && backing == previous.backing) {
            for (var key : changedKeys(previous)) {
                var current = tile(key);
                if (current != null && current != previous.tile(key) && !valid.test(current)) return false;
            }
            return true;
        }
        for (var tile : this) if (!valid.test(tile)) return false;
        return true;
    }

    private TreeSet<TileAddress> changedKeys(PixelTileStore previous) {
        var touched = new TreeSet<>(changes.navigableKeySet());
        touched.addAll(previous.changes.navigableKeySet());
        return touched;
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof PixelTileStore store)) return super.equals(other);
        if (size != store.size || encodedBytes != store.encodedBytes) return false;
        return backing == store.backing ? changes.equals(store.changes) : super.equals(other);
    }

    @Override public int size() { return size; }

    @Override public PixelTile get(int index) {
        Objects.checkIndex(index, size);
        if (changes.isEmpty()) return backing.tiles().get(index);
        int first = 0, end = segments.size();
        while (first < end) {
            int middle = first + (end - first) / 2;
            if (segments.get(middle).first() <= index) first = middle + 1;
            else end = middle;
        }
        var segment = segments.get(first - 1);
        return segment.tiles().get(index - segment.first());
    }

    @Override public Iterator<PixelTile> iterator() {
        return changes.isEmpty() ? backing.tiles().iterator()
            : segments.stream().flatMap(segment -> segment.tiles().stream()).iterator();
    }
}
