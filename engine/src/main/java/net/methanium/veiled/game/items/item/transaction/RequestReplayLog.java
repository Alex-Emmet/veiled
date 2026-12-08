package net.methanium.veiled.game.items.item.transaction;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.function.LongSupplier;

public final class RequestReplayLog<C, R> {
    public record Key(UUID actor, UUID requestId) {
        public Key {
            Objects.requireNonNull(actor);
            Objects.requireNonNull(requestId);
        }
    }

    public sealed interface Admission<R> {
        record Fresh<R>() implements Admission<R> {}
        record Replay<R>(R result) implements Admission<R> {}
        record Conflict<R>() implements Admission<R> {}
        record Unavailable<R>() implements Admission<R> {}
    }

    private static final int DEFAULT_OWNER_LIMIT = 256;
    private static final int DEFAULT_TOTAL_LIMIT = 16_384;
    private static final ReplayRetention<Object> UNOWNED = new ReplayRetention<>() {
        @Override public void retained(Key key, Object result) {}
        @Override public void retired(Key key, Object result) {}
    };

    private static final class Entry<C, R> {
        final C command;
        R result;
        Entry(C command) { this.command = command; }
    }

    private final Map<Key, Entry<C, R>> entries = new HashMap<>();
    private final Map<UUID, Integer> counts = new HashMap<>();
    private final PriorityQueue<Key> timed = new PriorityQueue<>(Comparator.comparingLong(key -> ItemRequestIds.issuedAt(key.requestId())));
    private final LongSupplier wallMillis;
    private final ReplayRetention<? super R> retention;
    private final int ownerLimit;
    private final int totalLimit;
    private long highWatermark;
    private boolean closed;

    public RequestReplayLog() {
        this(UNOWNED);
    }

    public RequestReplayLog(ReplayRetention<? super R> retention) {
        this(DEFAULT_OWNER_LIMIT, DEFAULT_TOTAL_LIMIT, ItemRequestIds::nowMillis, retention);
    }

    public RequestReplayLog(int ownerLimit, int totalLimit) {
        this(ownerLimit, totalLimit, ItemRequestIds::nowMillis);
    }

    RequestReplayLog(int ownerLimit, int totalLimit, LongSupplier wallMillis) {
        this(ownerLimit, totalLimit, wallMillis, UNOWNED);
    }

    RequestReplayLog(int ownerLimit, int totalLimit, LongSupplier wallMillis, ReplayRetention<? super R> retention) {
        if (ownerLimit <= 0 || totalLimit < ownerLimit) throw new IllegalArgumentException("Invalid replay capacity");
        this.ownerLimit = ownerLimit;
        this.totalLimit = totalLimit;
        this.wallMillis = Objects.requireNonNull(wallMillis);
        this.retention = Objects.requireNonNull(retention);
    }

    public Admission<R> admit(Key key, C command) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(command);
        if (closed) return new Admission.Unavailable<>();
        expire(wallMillis.getAsLong());
        boolean expires = ItemRequestIds.timed(key.requestId());
        if (expires) {
            long issuedAt = ItemRequestIds.issuedAt(key.requestId());
            if (issuedAt <= highWatermark - ItemRequestIds.RETENTION_MILLIS
                    || issuedAt > highWatermark + ItemRequestIds.FUTURE_SKEW_MILLIS) return new Admission.Unavailable<>();
        }
        var previous = entries.get(key);
        if (previous != null) {
            if (!previous.command.equals(command)) return new Admission.Conflict<>();
            return previous.result == null ? new Admission.Fresh<>() : new Admission.Replay<>(previous.result);
        }
        if (entries.size() >= totalLimit || counts.getOrDefault(key.actor(), 0) >= ownerLimit) return new Admission.Unavailable<>();
        entries.put(key, new Entry<>(command));
        counts.merge(key.actor(), 1, Integer::sum);
        if (expires) timed.add(key);
        return new Admission.Fresh<>();
    }

    public R remember(Key key, C command, R result) {
        var entry = entries.get(key);
        if (entry == null || !entry.command.equals(command)) throw new IllegalStateException("Request was not admitted");
        Objects.requireNonNull(result);
        if (entry.result != null && !entry.result.equals(result)) throw new IllegalStateException("Request already completed differently");
        if (entry.result == null) {
            entry.result = result;
            retention.retained(key, result);
        }
        return entry.result;
    }

    public R result(Key key) {
        expire(wallMillis.getAsLong());
        var entry = entries.get(key);
        return entry == null ? null : entry.result;
    }

    public void expire(long nowMillis) {
        highWatermark = Math.max(highWatermark, nowMillis);
        while (!timed.isEmpty() && ItemRequestIds.issuedAt(timed.element().requestId()) <= highWatermark - ItemRequestIds.RETENTION_MILLIS) {
            Key expired = timed.remove();
            var entry = entries.remove(expired);
            counts.computeIfPresent(expired.actor(), (actor, count) -> count == 1 ? null : count - 1);
            retire(expired, entry);
        }
    }

    private void retire(Key key, Entry<C, R> entry) {
        if (entry.result != null) retention.retired(key, entry.result);
    }

    public void close() {
        closed = true;
        entries.forEach(this::retire);
        entries.clear();
        counts.clear();
        timed.clear();
    }
}
