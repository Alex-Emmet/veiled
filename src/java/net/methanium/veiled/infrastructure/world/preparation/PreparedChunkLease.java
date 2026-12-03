package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.infrastructure.world.WorldWorkBudget;

import java.util.Set;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import net.minecraft.server.level.ServerLevel;

public final class PreparedChunkLease {
    private final ServerLevel level;
    private final Set<Long> chunks;
    private final int radius;
    private final LongConsumer releaseTicket;
    private final Consumer<PreparedChunkLease> retire;
    private final CompletableFuture<Void> released = new CompletableFuture<>();
    private final LinkedHashMap<Long, Runnable> partial = new LinkedHashMap<>();
    private Set<Long> retained;
    private java.util.Iterator<Long> cursor;
    private Long retry;
    private boolean fullRelease;
    private long releasedChunks;
    RuntimeException retirementFailure;

    PreparedChunkLease(ServerLevel level, Set<Long> chunks, int radius, LongConsumer releaseTicket,
            Consumer<PreparedChunkLease> retire) {
        this.level = level;
        this.chunks = chunks;
        this.radius = radius;
        this.releaseTicket = releaseTicket;
        this.retire = retire;
    }

    Set<Long> chunks() { return java.util.Collections.unmodifiableSet(chunks); }
    public long chunkCount() { return Math.addExact(chunks.size(), releasedChunks); }
    public int radius() { return radius; }
    public boolean released() { return released.isDone(); }
    public CompletableFuture<Void> releaseCompletion() { return released.copy(); }

    public void release() {
        requireOwner();
        if (fullRelease) return;
        fullRelease = true;
        retainOnly(Set.of());
    }

    void retainOnly(Set<Long> retained) {
        requireOwner();
        if (released()) return;
        this.retained = Set.copyOf(retained);
        cursor = chunks.iterator();
        retry = null;
        retire.accept(this);
    }

    void releaseChunk(long packed) {
        requireOwner();
        if (!chunks.contains(packed)) return;
        releaseTicket.accept(packed);
        chunks.remove(packed);
        releasedChunks = Math.incrementExact(releasedChunks);
    }

    void retireChunk(long packed, Runnable acknowledged) {
        requireOwner();
        if (!chunks.contains(packed) || partial.putIfAbsent(packed, acknowledged) != null)
            throw new IllegalStateException("Chunk is not available for retirement: " + packed);
        retire.accept(this);
    }

    int retire(int allowance) {
        return retire(allowance, null);
    }

    int retire(int allowance, WorldWorkBudget budget) {
        requireOwner();
        int examined = 0;
        while (examined < allowance && cursor == null && !partial.isEmpty()
                && (budget == null || budget.tryAction())) {
            var entry = partial.firstEntry();
            examined++;
            long chunk = entry.getKey();
            if (chunks.contains(chunk)) {
                if (!retireTicket(chunk)) return examined;
                chunks.remove(chunk);
                releasedChunks = Math.incrementExact(releasedChunks);
            }
            partial.pollFirstEntry();
            entry.getValue().run();
        }
        while (examined < allowance && cursor != null && (budget == null || budget.tryAction())) {
            if (retry == null) {
                if (!cursor.hasNext()) {
                    cursor = null;
                    if (fullRelease) released.complete(null);
                    break;
                }
                retry = cursor.next();
            }
            examined++;
            if (!retained.contains(retry)) {
                if (!retireTicket(retry)) return examined;
                cursor.remove();
                releasedChunks = Math.incrementExact(releasedChunks);
                var acknowledged = partial.remove(retry);
                retry = null;
                if (acknowledged != null) acknowledged.run();
            }
            retry = null;
        }
        return examined;
    }

    private boolean retireTicket(long chunk) {
        try {
            releaseTicket.accept(chunk);
            retirementFailure = null;
            return true;
        } catch (RuntimeException failure) {
            retirementFailure = failure;
            return false;
        }
    }

    boolean retiring() { return cursor != null || !partial.isEmpty(); }

    net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> levelId() { return level.dimension(); }

    private void requireOwner() {
        if (!level.getServer().isSameThread())
            throw new IllegalStateException("Chunk preparation lease must be released on the server thread");
    }
}
