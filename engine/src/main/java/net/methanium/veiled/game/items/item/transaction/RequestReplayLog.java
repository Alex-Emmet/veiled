package net.methanium.veiled.game.items.item.transaction;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class RequestReplayLog<C, R> {
    public record Key(UUID actor, UUID requestId) {}
    public sealed interface Admission<R> {
        record Fresh<R>() implements Admission<R> {}
        record Replay<R>(R result) implements Admission<R> {}
        record Conflict<R>() implements Admission<R> {}
    }

    private final Map<Key, C> commands = new HashMap<>();
    private final Map<Key, R> completed = new HashMap<>();

    public Admission<R> admit(Key key, C command) {
        Objects.requireNonNull(key);
        Objects.requireNonNull(command);
        C previous = commands.putIfAbsent(key, command);
        if (previous != null && !previous.equals(command)) return new Admission.Conflict<>();
        R result = completed.get(key);
        return result == null ? new Admission.Fresh<>() : new Admission.Replay<>(result);
    }

    public R remember(Key key, C command, R result) {
        Objects.requireNonNull(command);
        if (!commands.containsKey(key) || !commands.get(key).equals(command))
            throw new IllegalStateException("Request was not admitted");
        Objects.requireNonNull(result);
        R previous = completed.putIfAbsent(key, result);
        if (previous != null && !previous.equals(result)) throw new IllegalStateException("Request already completed differently");
        return previous == null ? result : previous;
    }

    public R result(Key key) { return completed.get(key); }
    public void clear() { commands.clear(); completed.clear(); }
}
