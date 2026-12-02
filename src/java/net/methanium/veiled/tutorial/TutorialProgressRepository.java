package net.methanium.veiled.tutorial;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.Submission;

final class TutorialProgressRepository {
    private static final int READ_LIMIT = 4;
    private static final int SETTLEMENT_LIMIT = 8;

    interface Jobs {
        <T> Submission<T> submit(PerformanceStage stage, Callable<T> operation);
    }

    enum State { UNLOADED, QUEUED, LOADING, RETRY_WAIT, READY, INVALID, UNAVAILABLE, WRITING }
    enum SaveOutcome { COMMITTED, PRIOR_RETAINED, UNRESOLVED, REJECTED }

    record ProgressVersion(UUID repositoryId, UUID playerId, long revision) {}
    record Snapshot(ProgressVersion version, TutorialProgress progress) {}
    private record Read(ProgressVersion owner, Submission<TutorialLoadResult> job) {}
    private record Attempt(Snapshot prior, TutorialProgress candidate, TutorialLoadResult.Invalid invalid,
            Consumer<SaveOutcome> continuation) {}
    private record WriteResult(SaveOutcome outcome, String preservedDigest) {}
    private record Write(Attempt attempt, Submission<WriteResult> job, boolean reconciliation) {}
    private record Reset(TutorialProgress candidate, CompletableFuture<Boolean> result) {}

    private static final class Entry {
        long revision;
        State state = State.UNLOADED;
        TutorialProgress progress;
        TutorialLoadResult.Invalid invalid;
        long retryAt;
        int rejections;
        Attempt unresolved;
        String preservedDigest;
    }

    private final UUID id = UUID.randomUUID();
    private final TutorialProgressStore store;
    private final Jobs jobs;
    private final Runnable changed;
    private final LongSupplier nanoTime;
    private final Map<UUID, Entry> entries = new LinkedHashMap<>();
    private final LinkedHashSet<UUID> queued = new LinkedHashSet<>();
    private final LinkedHashSet<UUID> explicitReads = new LinkedHashSet<>();
    private final Map<UUID, Read> reads = new LinkedHashMap<>();
    private final Map<UUID, Write> writes = new LinkedHashMap<>();
    private final Map<UUID, Reset> resets = new LinkedHashMap<>();
    private long revision;
    private boolean stopping;

    TutorialProgressRepository(TutorialProgressStore store, Jobs jobs, Runnable changed, LongSupplier nanoTime) {
        this.store = store;
        this.jobs = jobs;
        this.changed = changed;
        this.nanoTime = nanoTime;
    }

    void ensureLoaded(UUID player) {
        if (stopping || state(player) != State.UNLOADED) return;
        var entry = entries.computeIfAbsent(player, ignored -> new Entry());
        enqueue(player, entry);
    }

    State state(UUID player) {
        var entry = entries.get(player);
        return entry == null ? State.UNLOADED : entry.state;
    }

    Snapshot snapshot(UUID player) {
        var entry = entries.get(player);
        return entry != null && entry.state == State.READY ? new Snapshot(version(player, entry), entry.progress) : null;
    }

    void retryLoad(UUID player) {
        if (stopping) return;
        var entry = entries.get(player);
        if (entry == null) {
            explicitReads.add(player);
            ensureLoaded(player);
        } else if (entry.unresolved != null && entry.state == State.UNAVAILABLE) {
            submitWrite(player, entry, entry.unresolved, true);
        } else if (entry.state == State.INVALID || entry.state == State.UNAVAILABLE || entry.state == State.LOADING) {
            explicitReads.add(player);
            enqueue(player, entry);
            changed.run();
        }
    }

    private void enqueue(UUID player, Entry entry) {
        entry.revision = ++revision;
        entry.rejections = 0;
        entry.state = State.QUEUED;
        queued.add(player);
    }

    void tick(Predicate<UUID> retained) {
        settle(SETTLEMENT_LIMIT);
        if (stopping) return;
        admitResets();
        queued.removeIf(player -> !retained.test(player) && !explicitReads.contains(player) && !resets.containsKey(player));
        int slots = READ_LIMIT - reads.size();
        int attempts = slots;
        long now = nanoTime.getAsLong();
        for (UUID player : new ArrayList<>(queued)) {
            if (attempts == 0) break;
            var entry = entries.get(player);
            if (reads.containsKey(player) || entry.state == State.RETRY_WAIT && now - entry.retryAt < 0) continue;
            attempts--;
            queued.remove(player);
            var job = jobs.submit(PerformanceStage.TUTORIAL_PROGRESS_READ, () -> store.load(player));
            if (!job.admitted()) {
                entry.retryAt = now + (25_000_000L << Math.min(entry.rejections++, 5));
                entry.state = State.RETRY_WAIT;
                queued.add(player);
                continue;
            }
            entry.state = State.LOADING;
            reads.put(player, new Read(version(player, entry), job));
        }
        entries.entrySet().removeIf(item -> !retained.test(item.getKey()) && !queued.contains(item.getKey())
            && !reads.containsKey(item.getKey()) && !writes.containsKey(item.getKey()) && !resets.containsKey(item.getKey())
            && item.getValue().unresolved == null);
    }

    void save(Snapshot prior, TutorialProgress candidate, Consumer<SaveOutcome> continuation) {
        UUID player = candidate.playerId();
        var entry = entries.get(player);
        if (stopping || prior == null || !prior.equals(snapshot(player))) {
            continuation.accept(SaveOutcome.REJECTED);
            return;
        }
        submitWrite(player, entry, new Attempt(prior, candidate, null, continuation), false);
    }

    CompletableFuture<Boolean> reset(TutorialProgress candidate) {
        UUID player = candidate.playerId();
        var state = state(player);
        if (stopping || resets.containsKey(player) || state == State.WRITING || state == State.READY || state == State.UNAVAILABLE) {
            return CompletableFuture.completedFuture(false);
        }
        var result = new CompletableFuture<Boolean>();
        resets.put(player, new Reset(candidate, result));
        ensureLoaded(player);
        return result;
    }

    private void admitResets() {
        for (Reset reset : new ArrayList<>(resets.values())) {
            UUID player = reset.candidate().playerId();
            var entry = entries.get(player);
            switch (entry.state) {
                case INVALID -> {
                    var prior = new Snapshot(version(player, entry), null);
                    submitWrite(player, entry, new Attempt(prior, reset.candidate(), entry.invalid, outcome -> {
                        resets.remove(player);
                        reset.result().complete(outcome == SaveOutcome.COMMITTED);
                    }), false);
                }
                case READY, UNAVAILABLE -> {
                    resets.remove(player);
                    reset.result().complete(false);
                }
                default -> {}
            }
        }
    }

    private void submitWrite(UUID player, Entry entry, Attempt attempt, boolean reconciliation) {
        String preservedDigest = entry.preservedDigest;
        var job = jobs.submit(PerformanceStage.TUTORIAL_PROGRESS_WRITE, () -> reconciliation
            ? reconcile(attempt, preservedDigest) : write(attempt));
        if (!job.admitted()) {
            if (!reconciliation) attempt.continuation().accept(SaveOutcome.REJECTED);
            return;
        }
        if (!reconciliation) entry.preservedDigest = null;
        entry.state = State.WRITING;
        writes.put(player, new Write(attempt, job, reconciliation));
        changed.run();
    }

    private WriteResult write(Attempt attempt) {
        UUID player = attempt.candidate().playerId();
        String digest = null;
        if (attempt.invalid() != null) {
            try {
                digest = store.preserveInvalid(player, attempt.invalid());
                Veiled.LOGGER.info("Preserved invalid tutorial checkpoint for {} with SHA-256 {}", player, digest);
            } catch (IOException failure) {
                Veiled.LOGGER.warn("Could not preserve invalid tutorial checkpoint for {}", player, failure);
                return new WriteResult(SaveOutcome.PRIOR_RETAINED, null);
            }
        }
        try {
            store.save(attempt.candidate());
            return new WriteResult(SaveOutcome.COMMITTED, digest);
        } catch (IOException failure) {
            Veiled.LOGGER.warn("Tutorial checkpoint write needs reconciliation for {}", player, failure);
            return reconcile(attempt, digest);
        }
    }

    private WriteResult reconcile(Attempt attempt, String preservedDigest) {
        UUID player = attempt.candidate().playerId();
        try {
            var durable = store.load(player);
            if (durable instanceof TutorialLoadResult.Loaded loaded && loaded.progress().equals(attempt.candidate())) {
                if (!attempt.candidate().equals(attempt.prior().progress())) store.confirmReplacement(player);
                return new WriteResult(SaveOutcome.COMMITTED, preservedDigest);
            }
            if (attempt.invalid() != null && preservedDigest != null && store.matchesPreserved(player, preservedDigest)
                    || attempt.invalid() == null && (durable instanceof TutorialLoadResult.Missing && attempt.prior().progress() == null
                        || durable instanceof TutorialLoadResult.Loaded loaded && loaded.progress().equals(attempt.prior().progress()))) {
                return new WriteResult(SaveOutcome.PRIOR_RETAINED, preservedDigest);
            }
        } catch (IOException failure) {
            Veiled.LOGGER.warn("Could not confirm tutorial checkpoint settlement for {}", player, failure);
        }
        return new WriteResult(SaveOutcome.UNRESOLVED, preservedDigest);
    }

    private void settle(int maximum) {
        for (var item : new ArrayList<>(writes.entrySet())) {
            if (maximum == 0) return;
            if (!item.getValue().job().workerFinished().isDone()) continue;
            writes.remove(item.getKey());
            applyWrite(item.getKey(), item.getValue());
            maximum--;
        }
        for (var item : new ArrayList<>(reads.entrySet())) {
            if (maximum == 0) return;
            if (!item.getValue().job().workerFinished().isDone()) continue;
            reads.remove(item.getKey());
            applyRead(item.getKey(), item.getValue());
            maximum--;
        }
    }

    private void applyRead(UUID player, Read read) {
        var entry = entries.get(player);
        if (entry == null || !version(player, entry).equals(read.owner())) return;
        explicitReads.remove(player);
        TutorialLoadResult loaded;
        try {
            loaded = Objects.requireNonNull(read.job().completion().getNow(null));
        } catch (CompletionException | java.util.concurrent.CancellationException failure) {
            loaded = new TutorialLoadResult.Unavailable(new IOException("Tutorial read did not settle", failure));
        }
        entry.state = switch (loaded) {
            case TutorialLoadResult.Loaded value -> {
                entry.progress = value.progress();
                yield State.READY;
            }
            case TutorialLoadResult.Missing ignored -> {
                entry.progress = null;
                yield State.READY;
            }
            case TutorialLoadResult.Invalid invalid -> {
                entry.invalid = invalid;
                Veiled.LOGGER.warn("Invalid tutorial checkpoint for {}: {}", player, invalid.reason());
                yield State.INVALID;
            }
            case TutorialLoadResult.Unavailable unavailable -> {
                Veiled.LOGGER.warn("Could not load tutorial checkpoint for {}", player, unavailable.failure());
                yield State.UNAVAILABLE;
            }
        };
        entry.revision = ++revision;
        changed.run();
    }

    private void applyWrite(UUID player, Write write) {
        var entry = entries.get(player);
        var attempt = write.attempt();
        WriteResult result;
        try {
            result = Objects.requireNonNull(write.job().completion().getNow(null));
        } catch (CompletionException | java.util.concurrent.CancellationException failure) {
            Veiled.LOGGER.error("Tutorial checkpoint worker failed for {}", player, failure);
            result = new WriteResult(SaveOutcome.UNRESOLVED, entry.preservedDigest);
        }
        entry.preservedDigest = result.preservedDigest();
        switch (result.outcome()) {
            case COMMITTED -> {
                entry.revision = ++revision;
                entry.progress = attempt.candidate();
                entry.state = State.READY;
                entry.unresolved = null;
            }
            case PRIOR_RETAINED -> {
                entry.state = attempt.invalid() == null ? State.READY : State.INVALID;
                entry.unresolved = null;
            }
            case UNRESOLVED -> {
                entry.state = State.UNAVAILABLE;
                entry.unresolved = attempt;
            }
            case REJECTED -> throw new IllegalStateException("Admitted tutorial write rejected");
        }
        changed.run();
        if (!write.reconciliation()) attempt.continuation().accept(result.outcome());
    }

    private ProgressVersion version(UUID player, Entry entry) { return new ProgressVersion(id, player, entry.revision); }

    void beginShutdown() {
        stopping = true;
        queued.clear();
        explicitReads.clear();
        for (var item : new ArrayList<>(resets.entrySet())) {
            if (!writes.containsKey(item.getKey())) {
                resets.remove(item.getKey());
                item.getValue().result().complete(false);
            }
        }
    }

    boolean drainSettled() {
        settle(Integer.MAX_VALUE);
        return reads.isEmpty() && writes.isEmpty();
    }

    boolean hasUnresolvedWrites() {
        return entries.values().stream().anyMatch(entry -> entry.unresolved != null);
    }
}
