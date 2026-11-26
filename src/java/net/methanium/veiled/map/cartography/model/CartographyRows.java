package net.methanium.veiled.map.cartography.model;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public abstract class CartographyRows<T> extends AbstractList<T> {
    public static final int ROWS_PER_BLOCK = 32;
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
        return new BlockRows<>(blocks, identity);
    }

    public final int indexOfId(String id) {
        return indexOfId(id, 0, size());
    }

    public int nextWithin(int offset, Bounds region) {
        return Math.min(offset, size());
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

        BlockRows(List<? extends List<T>> blocks, Function<? super T, String> identity) {
            super(identity);
            this.blocks = List.copyOf(blocks);
            starts = new int[blocks.size() + 1];
            for (int block = 0; block < blocks.size(); block++)
                starts[block + 1] = Math.addExact(starts[block], blocks.get(block).size());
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
                if (blocks.get(block) instanceof Range<?> range) {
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
