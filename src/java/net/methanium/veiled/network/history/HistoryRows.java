package net.methanium.veiled.network.history;

import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.UUID;

public final class HistoryRows<T> extends AbstractList<T> implements RandomAccess {
    private final HistoryIndex<Long, T> rows;
    private final HistoryIndex<UUID, Long> identities;
    private final long next;

    private HistoryRows(HistoryIndex<Long, T> rows, HistoryIndex<UUID, Long> identities, long next) {
        this.rows = rows;
        this.identities = identities;
        this.next = next;
    }

    public static <T> HistoryRows<T> empty() {
        return new HistoryRows<>(null, null, 0);
    }

    public static <T> List<T> freeze(List<T> source) {
        return source instanceof HistoryRows<?> ? source : List.copyOf(source);
    }

    public HistoryRows<T> appended(T row) {
        return new HistoryRows<>(HistoryIndex.put(rows, next, Objects.requireNonNull(row)),
            identities, Math.incrementExact(next));
    }

    public HistoryRows<T> upserted(UUID id, T row) {
        var ordinal = HistoryIndex.find(identities, id);
        if (ordinal != null) {
            return new HistoryRows<>(HistoryIndex.put(rows, ordinal, Objects.requireNonNull(row)), identities, next);
        }
        return new HistoryRows<>(HistoryIndex.put(rows, next, Objects.requireNonNull(row)),
            HistoryIndex.put(identities, id, next), Math.incrementExact(next));
    }

    public HistoryRows<T> removed(UUID id) {
        var ordinal = HistoryIndex.find(identities, id);
        if (ordinal == null) return this;
        return new HistoryRows<>(HistoryIndex.remove(rows, ordinal), HistoryIndex.remove(identities, id), next);
    }

    @Override
    public T get(int index) {
        Objects.checkIndex(index, size());
        return rows.ordinal(index);
    }

    @Override
    public int size() { return HistoryIndex.size(rows); }
}
