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
import java.util.stream.Collectors;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.output.FinalResultSnapshot;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.presentation.recap.FinalMatchProjection;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.methanium.veiled.presentation.recap.model.RecapKey;

public final class MatchRecapArchive implements AutoCloseable {
    public enum State { PREPARING, READY, FAILED }
    public enum RetryResult { STARTED, ALREADY_PREPARING, ALREADY_READY, NOT_RETRYABLE }
    public static final class Entry {
        private final RecapKey key;
        private final long revision;
        private final Team winner;
        private final boolean aborted;
        private final Map<UUID, PersonalResult> audience;
        private final FinalMatchProjection.Identity sourceIdentity;
        private long sequence;
        private MatchRecap pending;
        private FinalMatchProjection source;
        private CompletableFuture<RecapArchivePageStore.Published> writing;
        private RecapArchivePageStore.Published ready;
        private State state;

        private Entry(RecapKey key, MatchRecap recap, Set<UUID> audience) {
            this.key = key;
            sourceIdentity = null;
            this.revision = recap.revision();
            this.winner = recap.winningTeam();
            this.aborted = recap.aborted();
            var results = new HashMap<UUID, PersonalResult>();
            audience.forEach(id -> results.put(id, PersonalResult.OBSERVER));
            recap.players().forEach(player -> results.computeIfPresent(player.id(), (id, ignored) -> player.result()));
            this.audience = Map.copyOf(results);
            pending = recap;
            state = State.PREPARING;
        }

        private Entry(RecapKey key, FinalMatchProjection source, Set<UUID> audience) {
            this.key = key;
            this.source = source;
            sourceIdentity = source.identity();
            var result = source.history().result();
            revision = MatchRecap.INITIAL_REVISION;
            aborted = result.decision() == null;
            winner = aborted ? Team.NEUTRAL : result.decision().outcome().winningTeam();
            var results = new HashMap<UUID, PersonalResult>();
            audience.forEach(id -> results.put(id, PersonalResult.OBSERVER));
            for (FinalResultSnapshot.Player player : result.players()) {
                results.computeIfPresent(player.id(), (id, ignored) -> PersonalResult.forTeams(player.team(), winner));
            }
            this.audience = Map.copyOf(results);
            state = State.PREPARING;
        }

        private Entry(RecapArchivePageStore.Published published) {
            var manifest = published.manifest();
            key = manifest.key();
            sourceIdentity = null;
            revision = manifest.revision();
            winner = manifest.winner();
            aborted = manifest.aborted();
            audience = published.audience();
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

        RecapArchiveManifest.FileReceipt legacy(UUID viewer) {
            var projection = ready == null ? null : ready.projection(viewer);
            return projection == null ? null : projection.manifest().legacy();
        }

        RecapArchiveManifest manifest(UUID viewer) {
            var projection = ready == null ? null : ready.projection(viewer);
            return projection == null ? null : projection.manifest();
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
    private final WorldIoExecutor compactWorker = new WorldIoExecutor("Veiled-Recap-Compact", 1);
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

    CompletableFuture<FinalMatchProjection.Compact> prepareCompact(FinalMatchProjection projection) {
        return compactWorker.supplyTimed(net.methanium.veiled.debug.performance.PerformanceStage.FINAL_HISTORY_PROJECTION,
            projection::prepareCompact);
    }

    public Entry capture(RecapKey key, MatchRecap recap, Set<UUID> audience) {
        if (!key.matchId().equals(recap.matchId())) throw new IllegalArgumentException("Recap key mismatch");
        return capture(key, () -> new Entry(key, recap, audience));
    }

    Entry capture(RecapKey key, FinalMatchProjection source, Set<UUID> audience) {
        var identity = source.identity();
        if (!key.matchId().equals(identity.match()) || !key.roomEpoch().equals(identity.room())) {
            throw new IllegalArgumentException("Recap key mismatch");
        }
        var old = entries.get(key);
        if (old != null && !identity.equals(old.sourceIdentity))
            throw new IllegalStateException("Recap key already belongs to another projection");
        return capture(key, () -> new Entry(key, source, audience));
    }

    private Entry capture(RecapKey key, java.util.function.Supplier<Entry> capture) {
        var old = entries.get(key);
        if (old != null) return old;
        if (draining) throw new IllegalStateException("Recap archive is draining");
        var entry = capture.get();
        entries.put(key, entry);
        awaiting.add(entry);
        return entry;
    }

    public Entry find(RecapKey key, UUID viewer) {
        if (draining) return null;
        var entry = entries.get(key);
        return entry != null && entry.audience.containsKey(viewer) ? entry : null;
    }

    public Entry latest(UUID viewer) {
        if (draining) return null;
        return entries.values().stream().filter(entry -> entry.sequence > 0 && entry.audience.containsKey(viewer))
            .max(Comparator.comparingLong(Entry::sequence)).orElse(null);
    }

    public List<Entry> entries() { return draining ? List.of() : List.copyOf(entries.values()); }

    boolean contains(RecapKey key) { return !draining && entries.containsKey(key); }

    public RetryResult retry(Entry entry) {
        if (draining || entries.get(entry.key) != entry) return RetryResult.NOT_RETRYABLE;
        if (entry.state == State.READY) return RetryResult.ALREADY_READY;
        if (entry.state == State.PREPARING) return RetryResult.ALREADY_PREPARING;

        entry.state = State.PREPARING;
        awaiting.add(entry);
        changed.add(entry);
        return RetryResult.STARTED;
    }

    List<Entry> advance() {
        if (draining) return List.of();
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
                entry.source = null;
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
        if (entry.source != null) return store.publish(entry.key, sequence, entry.source, entry.audience);
        return store.publish(entry.key, sequence, entry.pending, entry.audience);
    }

    WorldIoExecutor.Submission<byte[]> readLegacy(Entry entry, UUID viewer, int fragment) {
        if (find(entry.key, viewer) != entry || entry.legacy(viewer) == null) return null;
        var published = entry.ready.projection(viewer);
        return worker.submit(() -> store.legacyFragment(published, fragment));
    }

    WorldIoExecutor.Submission<RecapArchivePageStore.Page> readPage(Entry entry, UUID viewer,
            RecapArchiveSection section, String identity, long ordinal) {
        if (find(entry.key, viewer) != entry || entry.state != State.READY) return null;
        var published = entry.ready.projection(viewer);
        return worker.submit(() -> store.page(published, sectionId(section), identity, ordinal));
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

    CompletableFuture<Void> drain() {
        if (draining) return closed;
        draining = true;

        var remaining = entries.values().stream().filter(entry -> entry.pending != null || entry.source != null).toList();
        var retiredArchives = List.copyOf(retired);
        var recovering = recovery;
        long lastSequence = sequence;
        CompletableFuture.allOf(worker.drain(), compactWorker.drain()).whenComplete((ignored, failure) -> {
            if (remaining.isEmpty() && retiredArchives.isEmpty()) finishClose(failure);
            else Thread.ofVirtual().name("Veiled-Recap-Shutdown").start(() -> {
                Throwable closingFailure = failure;
                try {
                    finishPublications(remaining, retiredArchives, recovering, lastSequence);
                } catch (Throwable error) {
                    closingFailure = error;
                } finally {
                    for (var entry : remaining) {
                        entry.pending = null;
                        entry.source = null;
                        entry.writing = null;
                    }
                    finishClose(closingFailure);
                }
            });
        });
        recovery = null;
        readyBySequence.clear();
        awaiting.clear();
        changed.clear();
        retired.clear();
        return closed;
    }

    private void finishPublications(List<Entry> remaining,
            List<RecapArchivePageStore.Published> retiredArchives,
            CompletableFuture<List<RecapArchivePageStore.Published>> recovering, long lastSequence) throws java.io.IOException {
        long next = lastSequence;
        if (recovering != null && !recovering.isCompletedExceptionally()) {
            for (var archive : recovering.join()) next = Math.max(next, archive.manifest().sequence());
        }
        for (var entry : remaining) {
            if (!store.contains(entry.key)) publish(entry, entry.sequence == 0 ? ++next : entry.sequence);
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
        drain();
    }
}
