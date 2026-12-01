package net.methanium.veiled.map.cartography.model;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

public abstract class CartographyRows<T> extends AbstractList<T> {
    public static final int ROWS_PER_BLOCK = 32;

    public interface WeightedBlock {
        CartographyWeight accountingWeight();
    }
    private final Function<? super T, String> identity;

    public record Bounds(double left, double top, double right, double bottom) {
        public boolean intersects(Bounds other) {
            return left <= other.right && top <= other.bottom && right >= other.left && bottom >= other.top;
        }

        public Bounds union(Bounds other) {
            return new Bounds(Math.min(left, other.left), Math.min(top, other.top),
                Math.max(right, other.right), Math.max(bottom, other.bottom));
        }
    }

    protected CartographyRows() {
        this(null);
    }

    protected CartographyRows(Function<? super T, String> identity) {
        this.identity = identity;
    }

    public static <T> CartographyRows<T> freeze(List<T> rows) {
        return freeze(rows, null);
    }

    public static <T> CartographyRows<T> freeze(List<T> rows, Function<? super T, String> identity) {
        if (rows instanceof CartographyRows<T> stored && (identity == null || stored.identity != null)) return stored;
        var blocks = new ArrayList<List<T>>();
        for (int start = 0; start < rows.size(); start += ROWS_PER_BLOCK)
            blocks.add(List.copyOf(rows.subList(start, Math.min(start + ROWS_PER_BLOCK, rows.size()))));
        return new BlockRows<>(blocks, identity);
    }

    public static <T> CartographyRows<T> fromStorageBlocks(List<? extends List<T>> blocks, Function<? super T, String> identity) {
        // Callers supply immutable blocks so a stored block can keep its identity across edits.
        for (var block : blocks) {
            if (block.isEmpty() || block.size() > ROWS_PER_BLOCK)
                throw new IllegalArgumentException("Invalid cartography row block size");
        }
        var retained = new ArrayList<List<T>>();
        for (var block : blocks) retained.add(block instanceof WeightedBlock ? block : new StoredBlock<>(block));
        return new BlockRows<>(retained, identity);
    }

    private static final class StoredBlock<T> extends AbstractList<T> implements WeightedBlock {
        private final List<T> rows;
        private final CartographyWeight weight;

        StoredBlock(List<T> rows) {
            this(rows, conservativeWeight(rows.size()));
        }

        StoredBlock(List<T> rows, CartographyWeight weight) {
            this.rows = rows;
            this.weight = weight;
        }

        @Override public T get(int index) { return rows.get(index); }
        @Override public int size() { return rows.size(); }
        @Override public CartographyWeight accountingWeight() { return weight; }
    }

    public CartographyWeight accountingWeight() {
        return conservativeWeight(size());
    }

    private static CartographyWeight conservativeWeight(int rows) {
        return new CartographyWeight(Math.multiplyExact(rows, (long) CartographyWeight.MAX_ROW_BYTES), rows, Math.multiplyExact(rows, (long) CartographyLimits.POLYGON_VERTICES));
    }

    public final int indexOfId(String id) {
        return indexOfId(id, 0, size());
    }

    public int nextWithin(int offset, Bounds region) {
        return Math.min(offset, size());
    }

    public int nextWithin(int offset, int end, Bounds region) {
        return Math.min(end, nextWithin(offset, region));
    }

    protected int indexOfId(String id, int start, int end) {
        if (identity == null) throw new IllegalStateException("Cartography rows have no stable identity");
        for (int index = end - 1; index >= start; index--) {
            if (id.equals(identity.apply(get(index)))) return index;
        }
        return -1;
    }

    public CartographyRows<T> edit(int index, T value) {
        if (index == size()) Objects.requireNonNull(value);
        else {
            Objects.checkIndex(index, size());
            if (Objects.equals(get(index), value)) return this;
        }

        List<List<T>> before = storageBlocks();
        var next = new ArrayList<>(before);
        if (index == size() && (before.isEmpty() || before.getLast().size() == ROWS_PER_BLOCK)) {
            next.add(List.of(value));
        } else {
            int block = 0;
            int offset = index;
            while (block < before.size() - 1 && offset >= before.get(block).size())
                offset -= before.get(block++).size();
            var rows = new ArrayList<>(before.get(block));
            if (value == null) rows.remove(offset);
            else if (offset == rows.size()) rows.add(value);
            else rows.set(offset, value);

            if (rows.isEmpty()) next.remove(block);
            else next.set(block, List.copyOf(rows));
        }
        return new BlockRows<>(next, identity);
    }

    public final List<List<T>> storageBlocks() {
        if (this instanceof BlockRows<T> stored) return stored.blocks;
        var result = new ArrayList<List<T>>();
        for (int start = 0; start < size(); start += ROWS_PER_BLOCK)
            result.add(new Range<>(this, start, Math.min(start + ROWS_PER_BLOCK, size())));
        return List.copyOf(result);
    }

    private static final class Range<T> extends AbstractList<T> {
        private final CartographyRows<T> rows;
        private final int start;
        private final int end;

        Range(CartographyRows<T> rows, int start, int end) {
            this.rows = rows;
            this.start = start;
            this.end = end;
        }

        @Override public int size() {
            return end - start;
        }

        @Override public T get(int index) {
            return rows.get(start + Objects.checkIndex(index, size()));
        }

        int indexOfId(String id, int first, int last) {
            int found = rows.indexOfId(id, start + first, start + last);
            return found < 0 ? -1 : found - start;
        }
    }

    private static final class BlockRows<T> extends CartographyRows<T> {
        private final List<List<T>> blocks;
        private final int[] starts;
        private final CartographyWeight weight;

        BlockRows(List<? extends List<T>> blocks, Function<? super T, String> identity) {
            super(identity);
            var retained = new ArrayList<List<T>>();
            var summary = CartographyWeight.ZERO;
            for (var block : blocks) {
                if (block instanceof WeightedBlock weighted) {
                    summary = summary.plus(weighted.accountingWeight());
                    retained.add(block);
                } else if (block instanceof Range<?>) {
                    var rangeWeight = conservativeWeight(block.size());
                    summary = summary.plus(rangeWeight);
                    retained.add(new StoredBlock<>(block, rangeWeight));
                } else {
                    var blockWeight = CartographyWeight.ZERO;
                    for (var row : block) {
                        long bytes = 128;
                        long vertices = 0;
                        if (row instanceof MapElement.Label label) {
                            bytes += 4L * (label.id().length() + label.text().length());
                        } else if (row instanceof MapHotspot hotspot) {
                            bytes += CartographyWeight.MAX_ROW_BYTES;
                            vertices = hotspot.polygon().size();
                        } else if (row instanceof MapWorldRegion region) {
                            bytes += 4L * (region.id().length() + region.name().length());
                            vertices = region.footprint().size();
                            bytes += vertices * 16L;
                        }
                        blockWeight = blockWeight.plus(new CartographyWeight(bytes, 1, vertices));
                    }
                    summary = summary.plus(blockWeight);
                    retained.add(new StoredBlock<>(block, blockWeight));
                }
            }
            this.blocks = List.copyOf(retained);
            weight = summary;
            starts = new int[blocks.size() + 1];
            for (int block = 0; block < blocks.size(); block++)
                starts[block + 1] = Math.addExact(starts[block], blocks.get(block).size());
        }

        @Override public CartographyWeight accountingWeight() {
            return weight;
        }

        @Override public int size() {
            return starts[starts.length - 1];
        }

        @Override public T get(int index) {
            Objects.checkIndex(index, size());
            int block = Arrays.binarySearch(starts, index);
            if (block < 0) block = -block - 2;
            return blocks.get(block).get(index - starts[block]);
        }

        @Override public Iterator<T> iterator() {
            return blocks.stream().flatMap(List::stream).iterator();
        }

        @Override protected int indexOfId(String id, int start, int end) {
            for (int block = blocks.size() - 1; block >= 0; block--) {
                int first = Math.max(start, starts[block]);
                int last = Math.min(end, starts[block + 1]);
                if (first >= last) continue;
                var rows = blocks.get(block);
                if (rows instanceof StoredBlock<T> stored) rows = stored.rows;
                if (rows instanceof Range<?> range) {
                    int index = range.indexOfId(id, first - starts[block], last - starts[block]);
                    if (index >= 0) return starts[block] + index;
                } else {
                    int index = super.indexOfId(id, first, last);
                    if (index >= 0) return index;
                }
            }
            return -1;
        }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (other instanceof BlockRows<?> stored && Arrays.equals(starts, stored.starts))
                return blocks.equals(stored.blocks);
            return super.equals(other);
        }
    }
}
