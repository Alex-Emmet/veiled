package net.methanium.veiled.infrastructure.world.runtime;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class RuntimeTemplateAvailability {
    private static final long REFRESH_TICKS = 600;

    private record Key(String id, long revision, boolean allowLegacyEditor) {}
    private record Descriptor(WorldState state, String stem) {}

    private static final class Entry {
        final CompletableFuture<WorldState> result = new CompletableFuture<>();
        long verifiedAt;
    }

    private record Probe(Key key, Entry entry, WorldIoExecutor.Submission<Descriptor> work) {}

    private final WorldTemplateStore store;
    private final WorldIoExecutor io;
    private final Predicate<String> hasStem;
    private final CompletableFuture<Void> recovery;
    private final Executor owner;
    private final LongSupplier ticks;
    private final Map<Key, Entry> entries = new LinkedHashMap<>();
    private final LinkedHashMap<Key, Entry> waiting = new LinkedHashMap<>();
    private Probe pending;
    private boolean stopping;

    RuntimeTemplateAvailability(WorldTemplateStore store, WorldIoExecutor io, Predicate<String> hasStem,
            CompletableFuture<Void> recovery, Executor owner, LongSupplier ticks) {
        this.store = store;
        this.io = io;
        this.hasStem = hasStem;
        this.recovery = recovery;
        this.owner = owner;
        this.ticks = ticks;
        recovery.whenCompleteAsync((ignored, failure) -> advance(), owner);
    }

    WorldState state(String id, long revision, boolean allowLegacyEditor) {
        if (stopping || recovery.isCompletedExceptionally()) return WorldState.FAILED;
        var entry = entry(new Key(id, revision, allowLegacyEditor));
        advance();
        return entry.result.getNow(WorldState.PENDING);
    }

    CompletableFuture<WorldState> ready(String id, long revision, boolean allowLegacyEditor) {
        if (stopping || recovery.isCompletedExceptionally()) return CompletableFuture.completedFuture(WorldState.FAILED);
        var entry = entry(new Key(id, revision, allowLegacyEditor));
        advance();
        return entry.result.copy();
    }

    private Entry entry(Key key) {
        var current = entries.get(key);
        if (current != null && (!current.result.isDone() || ticks.getAsLong() - current.verifiedAt < REFRESH_TICKS))
            return current;

        var replacement = new Entry();
        entries.put(key, replacement);
        waiting.put(key, replacement);
        return replacement;
    }

    void advance() {
        if (pending != null && pending.work().workerFinished().isDone()) settle(ticks.getAsLong());
        if (stopping || pending != null || !recovery.isDone()) return;
        if (recovery.isCompletedExceptionally()) {
            var rejected = List.copyOf(waiting.values());
            waiting.clear();
            rejected.forEach(entry -> entry.result.complete(WorldState.FAILED));
            return;
        }

        var next = waiting.firstEntry();
        if (next == null) return;
        var key = next.getKey();
        var work = io.submit(() -> inspect(key));
        if (work.admitted()) {
            waiting.remove(key);
            pending = new Probe(key, next.getValue(), work);
            work.workerFinished().whenCompleteAsync((ignored, failure) -> advance(), owner);
        }
    }

    private Descriptor inspect(Key key) {
        if (!store.exists(key.id(), key.revision())) return new Descriptor(WorldState.UNAVAILABLE, null);
        if ((!key.allowLegacyEditor() || store.hasManifest(key.id(), key.revision()))
                && !store.validate(key.id(), key.revision()).valid()) return new Descriptor(WorldState.FAILED, null);
        var template = store.require(key.id(), key.revision());
        return new Descriptor(WorldState.AVAILABLE, template.stemSourceId());
    }

    private void settle(long tick) {
        var probe = pending;
        pending = null;
        if (entries.get(probe.key()) != probe.entry()) return;

        WorldState state;
        try {
            var result = probe.work().completion().join();
            state = result.state() == WorldState.AVAILABLE && !hasStem.test(result.stem())
                ? WorldState.UNAVAILABLE : result.state();
        } catch (RuntimeException failure) {
            Veiled.LOGGER.warn("Could not verify template {}@{}", probe.key().id(), probe.key().revision(), failure);
            state = WorldState.FAILED;
        }
        probe.entry().verifiedAt = tick;
        probe.entry().result.complete(state);
    }

    void invalidate(String id) {
        var invalidated = entries.entrySet().stream().filter(entry -> id == null || entry.getKey().id().equals(id)).toList();
        for (var entry : invalidated) {
            entries.remove(entry.getKey());
            waiting.remove(entry.getKey());
        }
        for (var entry : invalidated) entry.getValue().result.complete(WorldState.PENDING);
    }

    void stop() {
        stopping = true;
        invalidate(null);
    }
}
