package net.methanium.veiled.server.recap;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.recap.RecapArchiveRecords;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.presentation.recap.FinalMatchProjection;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.methanium.veiled.presentation.recap.model.RecapKey;

public final class MatchRecapArchive implements AutoCloseable {
    public enum State { PREPARING, READY, FAILED }
    public enum RetryResult { STARTED, ALREADY_PREPARING, ALREADY_READY, NOT_RETRYABLE }
    record DetachedCapture(RecapKey key, Set<UUID> audience, FinalMatchProjection projection,
            CompletableFuture<FinalMatchProjection.Result> result) {}

    public static final class Entry {
        private final RecapKey key;
        private final long revision;
        private final Team winner;
        private final boolean aborted;
        private final Map<UUID, PersonalResult> audience;
        private final long generation, terminalFact, outcomeFact;
        private long sequence;
        private MatchRecap pending;
        private CompletableFuture<RecapArchivePageStore.Published> writing;
        private RecapArchivePageStore.Published ready;
        private State state;
        private boolean retryable;

        private Entry(RecapKey key, MatchRecap recap, Set<UUID> audience, long generation,
                long terminalFact, long outcomeFact, boolean projectionFailed) {
            this.key = key;
            this.revision = recap.revision();
            this.winner = recap.winningTeam();
            this.aborted = recap.aborted();
            var results = new HashMap<UUID, PersonalResult>();
            audience.forEach(id -> results.put(id, PersonalResult.OBSERVER));
            recap.players().forEach(player -> results.computeIfPresent(player.id(), (id, ignored) -> player.result()));
            this.audience = Map.copyOf(results);
            this.generation = generation;
            this.terminalFact = terminalFact;
            this.outcomeFact = outcomeFact;
            pending = projectionFailed ? null : recap;
            retryable = !projectionFailed;
            state = projectionFailed ? State.FAILED : State.PREPARING;
        }

        private Entry(RecapArchivePageStore.Published published) {
            var manifest = published.manifest();
            key = manifest.key();
            revision = manifest.revision();
            winner = manifest.winner();
            aborted = manifest.aborted();
            audience = published.audience();
            generation = manifest.generation();
            terminalFact = manifest.terminalFact();
            outcomeFact = manifest.outcomeFact();
            sequence = manifest.sequence();
            ready = published;
            state = State.READY;
        }

        public RecapKey key() { return key; }
        public long revision() { return revision; }
        public Team winner() { return winner; }
        public boolean aborted() { return aborted; }
        public Set<UUID> audience() { return audience.keySet(); }
        public long sequence() { return sequence; }
        public State state() { return state; }

        RecapArchiveManifest.FileReceipt legacy() {
            return ready == null ? null : ready.manifest().legacy();
        }

        RecapArchiveManifest manifest() {
            return ready.manifest();
        }

        public PersonalResult result(UUID viewer) {
            return audience.getOrDefault(viewer, PersonalResult.OBSERVER);
        }
    }

    private static final Set<String> SECTIONS = EnumSet.allOf(RecapArchiveSection.class).stream()
        .map(MatchRecapArchive::sectionId).collect(Collectors.toUnmodifiableSet());
    private static final Map<Path, CompletableFuture<Void>> owners = new HashMap<>();
    private final Map<RecapKey, Entry> entries = new LinkedHashMap<>();
    private final Map<Long, Entry> readyBySequence = new TreeMap<>();
    private final Set<Entry> awaiting = new LinkedHashSet<>();
    private final Set<Entry> changed = new LinkedHashSet<>();
    private final ArrayDeque<RecapArchivePageStore.Published> retired = new ArrayDeque<>();
    private final RecapArchivePageStore store;
    private final RecapArchivePolicy policy;
    private final Path directory;
    private final CompletableFuture<Void> closed = new CompletableFuture<>();
    private final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Recap-Output", 2);
    private CompletableFuture<List<RecapArchivePageStore.Published>> recovery;
    private CompletableFuture<Void> deleting;
    private long sequence;
    private long retainedBytes;
    private boolean draining;

    public MatchRecapArchive(Path directory) {
        this(directory, RecapArchivePolicy.DEFAULT);
    }

    MatchRecapArchive(Path directory, RecapArchivePolicy policy) {
        this.directory = directory.toAbsolutePath().normalize();
        this.store = new RecapArchivePageStore(this.directory, SECTIONS);
        this.policy = policy;
        CompletableFuture<Void> predecessor;
        synchronized (owners) {
            predecessor = owners.put(this.directory, closed);
        }
        recovery = worker.supply(() -> {
            if (predecessor != null) predecessor.handle((ignored, failure) -> null).join();
            return store.recover();
        });
    }

    CompletableFuture<FinalMatchProjection.Result> project(FinalMatchProjection projection) {
        return worker.supplyTimed(net.methanium.veiled.debug.performance.PerformanceStage.FINAL_HISTORY_PROJECTION,
            projection::project);
    }

    public Entry capture(RecapKey key, MatchRecap recap, Set<UUID> audience) {
        return capture(key, recap, audience, null, false);
    }

    Entry capture(RecapKey key, MatchRecap recap, Set<UUID> audience, FinalMatchProjection.Identity identity,
            boolean projectionFailed) {
        if (draining) throw new IllegalStateException("Recap archive is draining");
        var old = entries.get(key);
        if (old != null) return old;
        if (!key.matchId().equals(recap.matchId())) throw new IllegalArgumentException("Recap key mismatch");
        long generation = identity == null ? 0 : identity.generation();
        long terminalFact = identity == null ? recap.bounds().historyThroughFactId() : identity.throughFact();
        long outcomeFact = identity == null ? 0 : identity.outcomeFact();
        var entry = new Entry(key, recap, audience, generation, terminalFact, outcomeFact, projectionFailed);
        entries.put(key, entry);
        awaiting.add(entry);
        return entry;
    }

    public Entry find(RecapKey key, UUID viewer) {
        var entry = entries.get(key);
        return entry != null && entry.audience.containsKey(viewer) ? entry : null;
    }

    public Entry latest(UUID viewer) {
        return entries.values().stream().filter(entry -> entry.sequence > 0 && entry.audience.containsKey(viewer))
            .max(Comparator.comparingLong(Entry::sequence)).orElse(null);
    }

    public List<Entry> entries() { return List.copyOf(entries.values()); }

    boolean contains(RecapKey key) { return entries.containsKey(key); }

    public RetryResult retry(Entry entry) {
        if (entries.get(entry.key) != entry) return RetryResult.NOT_RETRYABLE;
        if (entry.state == State.READY) return RetryResult.ALREADY_READY;
        if (entry.state == State.PREPARING) return RetryResult.ALREADY_PREPARING;
        if (!entry.retryable) return RetryResult.NOT_RETRYABLE;

        entry.state = State.PREPARING;
        awaiting.add(entry);
        changed.add(entry);
        return RetryResult.STARTED;
    }

    List<Entry> advance() {
        if (recovery != null) {
            if (!recovery.isDone()) return List.of();
            try {
                for (var published : recovery.join()) {
                    var recovered = new Entry(published);
                    sequence = Math.max(sequence, recovered.sequence);
                    var provisional = entries.put(recovered.key, recovered);
                    if (provisional != null) awaiting.remove(provisional);
                    retain(recovered);
                    changed.add(recovered);
                }
            } catch (CompletionException failure) {
                Veiled.LOGGER.error("Could not recover completed recap archives", failure.getCause());
            }
            recovery = null;
        }

        var iterator = awaiting.iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.sequence == 0) {
                entry.sequence = ++sequence;
                changed.add(entry);
            }
            if (entry.state == State.FAILED) {
                iterator.remove();
                continue;
            }
            if (entry.writing == null) start(entry);
            if (entry.writing == null || !entry.writing.isDone()) continue;

            try {
                entry.ready = entry.writing.join();
                entry.pending = null;
                entry.state = State.READY;
                retain(entry);
            } catch (CompletionException failure) {
                entry.state = State.FAILED;
                Veiled.LOGGER.warn("Could not publish recap archive {}", entry.key, failure.getCause());
            }
            entry.writing = null;
            changed.add(entry);
            iterator.remove();
        }
        expire();
        deleteRetired();
        var updates = List.copyOf(changed);
        changed.clear();
        return updates;
    }

    private void start(Entry entry) {
        long publicationSequence = entry.sequence;
        var submission = worker.submit(() -> publish(entry, publicationSequence));
        if (submission.admitted()) entry.writing = submission.completion();
    }

    private RecapArchivePageStore.Published publish(Entry entry, long sequence) throws java.io.IOException {
        var recap = entry.pending;
        Map<String, RecapArchiveSectionFile.Records> records = new HashMap<>();
        for (var section : RecapArchiveSection.values()) {
            records.put(sectionId(section), writer -> RecapArchiveRecords.write(recap, section, row -> writer.record(row::write)));
        }
        return store.publish(entry.key, sequence, entry.generation, entry.terminalFact, entry.outcomeFact,
            recap, entry.audience, records);
    }

    WorldIoExecutor.Submission<byte[]> readLegacy(Entry entry, UUID viewer, int fragment) {
        if (find(entry.key, viewer) != entry || entry.legacy() == null) return null;
        var published = entry.ready;
        return worker.submit(() -> store.legacyFragment(published, fragment));
    }

    WorldIoExecutor.Submission<RecapArchiveSectionFile.Page> readPage(Entry entry, UUID viewer,
            RecapArchiveSection section, long ordinal) {
        if (find(entry.key, viewer) != entry || entry.state != State.READY) return null;
        var published = entry.ready;
        return worker.submit(() -> store.page(published, sectionId(section), ordinal));
    }

    private void retain(Entry entry) {
        readyBySequence.put(entry.sequence, entry);
        retainedBytes = Math.addExact(retainedBytes, entry.ready.bytes());
    }

    private void expire() {
        long oldest = policy.maxAgeMillis() == 0 ? Long.MIN_VALUE : System.currentTimeMillis() - policy.maxAgeMillis();
        var iterator = readyBySequence.values().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (retainedBytes <= policy.diskBytes() && entry.ready.manifest().committedMillis() >= oldest) {
                if (policy.maxAgeMillis() == 0) break;
                continue;
            }
            iterator.remove();
            entries.remove(entry.key, entry);
            changed.remove(entry);
            retired.addLast(entry.ready);
            retainedBytes -= entry.ready.bytes();
        }
    }

    private void deleteRetired() {
        if (deleting != null && !deleting.isDone()) return;
        if (deleting != null) {
            try {
                deleting.join();
            } catch (CompletionException failure) {
                Veiled.LOGGER.warn("Could not reclaim retired recap archive", failure.getCause());
            }
            deleting = null;
        }
        var next = retired.peekFirst();
        if (next == null) return;

        var submission = worker.<Void>submit(() -> {
            store.retire(next);
            return null;
        });
        if (submission.admitted()) {
            retired.removeFirst();
            deleting = submission.completion();
        }
    }

    private static String sectionId(RecapArchiveSection section) {
        return Integer.toString(section.tag());
    }

    CompletableFuture<Void> drain(List<DetachedCapture> captures) {
        if (draining) return closed;
        draining = true;

        var remaining = entries.values().stream().filter(entry -> entry.pending != null).toList();
        var retiredArchives = List.copyOf(retired);
        var recovering = recovery;
        long lastSequence = sequence;
        worker.drain().whenComplete((ignored, failure) -> {
            if (remaining.isEmpty() && captures.isEmpty() && retiredArchives.isEmpty()) finishClose(failure);
            else Thread.ofVirtual().name("Veiled-Recap-Shutdown").start(() -> {
                Throwable closingFailure = failure;
                try {
                    finishPublications(remaining, captures, retiredArchives, recovering, lastSequence);
                } catch (Throwable error) {
                    closingFailure = error;
                } finally {
                    finishClose(closingFailure);
                }
            });
        });
        entries.clear();
        readyBySequence.clear();
        awaiting.clear();
        changed.clear();
        retired.clear();
        return closed;
    }

    private void finishPublications(List<Entry> remaining, List<DetachedCapture> captures,
            List<RecapArchivePageStore.Published> retiredArchives,
            CompletableFuture<List<RecapArchivePageStore.Published>> recovering, long lastSequence) throws java.io.IOException {
        long next = lastSequence;
        if (recovering != null && !recovering.isCompletedExceptionally()) {
            for (var archive : recovering.join()) next = Math.max(next, archive.manifest().sequence());
        }
        for (var entry : remaining) {
            if (!store.contains(entry.key)) publish(entry, entry.sequence == 0 ? ++next : entry.sequence);
        }
        for (var capture : captures) {
            if (store.contains(capture.key())) continue;
            FinalMatchProjection.Result result;
            try {
                result = capture.result().join();
            } catch (CompletionException failed) {
                if (!(failed.getCause() instanceof RejectedExecutionException)) throw failed;
                result = capture.projection().project();
            }
            if (result.recapFailure() != null) continue;
            var identity = result.identity();
            if (!identity.equals(capture.projection().identity())) throw new IllegalStateException("Stale recap archive projection");
            var entry = new Entry(capture.key(), result.recap(), capture.audience(), identity.generation(),
                identity.throughFact(), identity.outcomeFact(), false);
            publish(entry, ++next);
        }
        for (var archive : retiredArchives) store.retire(archive);
    }

    private void finishClose(Throwable failure) {
        synchronized (owners) {
            owners.remove(directory, closed);
        }
        if (failure == null) closed.complete(null);
        else closed.completeExceptionally(failure);
    }

    @Override public void close() {
        drain(List.of());
    }
}
