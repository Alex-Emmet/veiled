package net.methanium.veiled.game.mechanics.resolution;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

public final class SegmentedList<T> extends AbstractList<T> implements RandomAccess {
    private static final int SEGMENT_SIZE = 256;
    private static final int DIRECTORY_BITS = 5;
    private static final int DIRECTORY_WIDTH = 1 << DIRECTORY_BITS;
    private static final int DIRECTORY_SHIFT = 20;
    private final Directory segments;
    private final List<T> tail;
    private final int size;

    private record Directory(Object[] entries) {
        Directory append(int index, int shift, List<?> segment) {
            var copy = entries.clone();
            int position = (index >>> shift) & (DIRECTORY_WIDTH - 1);
            if (shift == 0) {
                copy[position] = segment;
            } else {
                var child = (Directory) copy[position];
                if (child == null) child = new Directory(new Object[DIRECTORY_WIDTH]);
                copy[position] = child.append(index, shift - DIRECTORY_BITS, segment);
            }
            return new Directory(copy);
        }

        List<?> segment(int index) {
            var node = this;
            for (int shift = DIRECTORY_SHIFT; shift > 0; shift -= DIRECTORY_BITS) {
                node = (Directory) node.entries[(index >>> shift) & (DIRECTORY_WIDTH - 1)];
            }
            return (List<?>) node.entries[index & (DIRECTORY_WIDTH - 1)];
        }
    }

    private SegmentedList(Directory segments, List<T> tail, int size) {
        this.segments = segments;
        this.tail = tail;
        this.size = size;
    }

    @SuppressWarnings("unchecked")
    public static <T> List<T> freeze(List<? extends T> values) {
        return values instanceof SegmentedList<?> ? (List<T>) values : List.copyOf(values);
    }

    @Override
    public T get(int index) {
        Objects.checkIndex(index, size);
        if (index >= size - tail.size()) return tail.get(index % SEGMENT_SIZE);
        return element(segments, index);
    }

    @SuppressWarnings("unchecked")
    private static <T> T element(Directory segments, int index) {
        return (T) segments.segment(index / SEGMENT_SIZE).get(index % SEGMENT_SIZE);
    }

    @Override
    public int size() { return size; }

    public static final class Builder<T> {
        private Directory segments = new Directory(new Object[DIRECTORY_WIDTH]);
        private final List<T> current = new ArrayList<>();
        private List<T> snapshot;
        private int size;
        private boolean sealed;

        public void add(T value) {
            if (sealed) throw new IllegalStateException("List already sealed");
            int nextSize = Math.incrementExact(size);
            current.add(Objects.requireNonNull(value));
            size = nextSize;
            snapshot = null;
            if (current.size() == SEGMENT_SIZE) {
                segments = segments.append((size - 1) / SEGMENT_SIZE, DIRECTORY_SHIFT, List.copyOf(current));
                current.clear();
            }
        }

        public T get(int index) {
            Objects.checkIndex(index, size);
            if (index >= size - current.size()) return current.get(index % SEGMENT_SIZE);
            return element(segments, index);
        }

        public int size() { return size; }
        public boolean isEmpty() { return size == 0; }

        public List<T> snapshot() {
            if (snapshot == null) snapshot = new SegmentedList<>(segments, List.copyOf(current), size);
            return snapshot;
        }

        public List<T> seal() {
            if (sealed) throw new IllegalStateException("List already sealed");
            sealed = true;
            return snapshot();
        }
    }
}
