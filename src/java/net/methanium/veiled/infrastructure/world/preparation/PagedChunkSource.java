package net.methanium.veiled.infrastructure.world.preparation;

import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

/** One admitted page and one owned read at a time, regardless of total coverage. */
final class PagedChunkSource implements ChunkLoadQueue.Source {
    private final ChunkPlanIdentity identity;
    private final ChunkPlanReader reader;
    private final WorldIoExecutor workers;
    private final int candidates, results, admittedPages;
    private final Consumer<ChunkPlanPage> admitted;
    private final IoCancellation cancellation = new IoCancellation();
    private final ArrayDeque<ArrayDeque<PlannedChunk>> pages = new ArrayDeque<>();
    private final EnumSet<ChunkPriority> sealed = EnumSet.noneOf(ChunkPriority.class);
    private WorldIoExecutor.Submission<ChunkPlanPage> reading;
    private WorldIoExecutor.Submission<Void> closing;
    private long ordinal, examined;
    private boolean exhausted, cancelled;

    PagedChunkSource(ChunkPlanIdentity identity, ChunkPlanReader reader, WorldIoExecutor workers,
            int candidates, int results, Consumer<ChunkPlanPage> admitted) {
        this(identity, reader, workers, candidates, results, 1, admitted);
    }

    PagedChunkSource(ChunkPlanIdentity identity, ChunkPlanReader reader, WorldIoExecutor workers,
            int candidates, int results, int admittedPages, Consumer<ChunkPlanPage> admitted) {
        if (candidates < 1 || results < 1 || admittedPages < 1)
            throw new IllegalArgumentException("Chunk page allowances must be positive");
        this.identity = identity;
        this.admittedPages = admittedPages;
        this.reader = reader;
        this.workers = workers;
        this.candidates = candidates;
        this.results = results;
        this.admitted = admitted;
    }

    @Override public Long poll() {
        if (pages.isEmpty()) return null;
        var page = pages.getFirst();
        var next = page.removeFirst();
        if (page.isEmpty()) pages.removeFirst();
        return next.packed();
    }

    @Override public long examinedCandidates() { return examined; }

    @Override public boolean exhausted() { return exhausted && pages.isEmpty(); }

    @Override public void tick() {
        if (reading != null && reading.workerFinished().isDone()) {
            var owned = reading;
            reading = null;
            if (!cancelled) {
                var next = owned.completion().join();
                validate(next);
                ordinal = Math.incrementExact(ordinal);
                examined = Math.addExact(examined, next.examinedCandidates());
                sealed.addAll(next.sealedPriorities());
                if (!next.entries().isEmpty()) pages.addLast(new ArrayDeque<>(next.entries()));
                exhausted = next.availability() == PlanAvailability.EXHAUSTED;
                admitted.accept(next);
            }
        }
        if (closing != null && closing.workerFinished().isDone() && closing.completion().isCompletedExceptionally())
            closing = null;
        if ((cancelled || exhausted) && reading == null) closeReader();
        if (cancelled || exhausted || reading != null || pages.size() >= admittedPages) return;
        reading = workers.submit(() -> reader.next(candidates, results, cancellation));
        if (!reading.admitted()) {
            reading = null;
        }
    }

    private void validate(ChunkPlanPage next) {
        if (!identity.equals(next.identity()) || next.ordinal() != ordinal
                || next.examinedCandidates() > candidates || next.entries().size() > results)
            throw new IllegalStateException("Invalid or stale chunk plan page");
        var unique = new java.util.HashSet<Long>();
        for (var entry : next.entries()) {
            if (sealed.contains(entry.priority()) || !unique.add(entry.packed()))
                throw new IllegalStateException("Duplicate or sealed chunk entry");
        }
    }

    private void closeReader() {
        if (closing != null) return;
        var submitted = workers.submit(() -> { reader.close(); return (Void) null; });
        if (submitted.admitted()) closing = submitted;
    }

    @Override public void cancel() {
        cancelled = true;
        cancellation.request();
        pages.clear();
    }

    @Override public boolean settled() {
        return reading == null && closing != null && closing.workerFinished().isDone() && !closing.completion().isCompletedExceptionally();
    }
}
