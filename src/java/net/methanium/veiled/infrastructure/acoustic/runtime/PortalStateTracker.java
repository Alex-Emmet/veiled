package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.function.LongPredicate;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.geometry.PortalDescriptor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

public final class PortalStateTracker {
    private static final int RECONCILIATION_TICKS = 20;
    private static final int MAX_RECONCILIATION_PER_TICK = 64;
    private static final int CHUNKS_PER_READ = 16;
    private final Function<PortalDescriptor, PortalRuntimeState> readState;
    private final LongPredicate available;
    private final List<PortalDescriptor> ordered;
    private PortalStateSnapshot states = PortalStateSnapshot.EMPTY;
    private final Map<Long, PortalDescriptor> descriptors;
    private final LinkedHashMap<Long, List<PortalDescriptor>> byChunk;
    private final Set<Long> dirty = new LinkedHashSet<>();
    private final LinkedHashMap<Long, Integer> dirtyChunks = new LinkedHashMap<>();
    private final AcousticTopology paged;
    private final Executor worker;
    private final LinkedHashMap<Long, Long> pendingChunks = new LinkedHashMap<>();
    private final LinkedHashSet<Long> unreadableChunks = new LinkedHashSet<>();
    private final Set<Long> chunksWithoutPortals = new java.util.HashSet<>();
    private record ChunkRead(long chunk, long request, List<PortalDescriptor> portals, IOException failure) {}
    private CompletableFuture<List<ChunkRead>> chunkReads;
    private long request;
    private int seedCursor;
    private int cursor;
    private int reconciliationTick;
    private long revision;

    PortalStateTracker(AcousticTopology topology, AcousticChunkMembership<LevelChunk> chunks,
            Set<Long> loaded, Executor worker) {
        this.worker = worker;
        paged = topology.paged() ? topology : null;
        readState = portal -> {
            var chunk = chunks.observed(chunk(portal.position()));
            return chunk == null ? PortalRuntimeState.invalid() : PortalRuntimeState.read(portal, chunk.getBlockState(portal.position()));
        };
        available = key -> chunks.observed(key) != null;
        ordered = paged == null ? topology.portals() : List.of();
        descriptors = new HashMap<>();
        byChunk = new LinkedHashMap<>();
        if (paged == null) {
            for (var portal : ordered) index(portal);
        } else {
            for (long key : loaded) markChunkDirty(key);
        }
    }

    public PortalStateTracker(List<PortalDescriptor> portals, Function<PortalDescriptor, PortalRuntimeState> readState) {
        this.readState = readState;
        available = ignored -> true;
        ordered = List.copyOf(portals);
        paged = null;
        worker = null;
        descriptors = new HashMap<>();
        byChunk = new LinkedHashMap<>();
        for (var portal : ordered) index(portal);
    }

    private void index(PortalDescriptor portal) {
        var pos = portal.position();
        descriptors.put(pos.asLong(), portal);
        byChunk.computeIfAbsent(chunk(pos), ignored -> new ArrayList<>()).add(portal);
    }

    private static long chunk(BlockPos pos) {
        return ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4);
    }

    void markChunkDirty(long chunk) {
        if (paged != null) {
            unreadableChunks.remove(chunk);
            if (available.test(chunk)) {
                if (!byChunk.containsKey(chunk) && !chunksWithoutPortals.contains(chunk)) pendingChunks.put(chunk, ++request);
            } else {
                pendingChunks.remove(chunk);
                chunksWithoutPortals.remove(chunk);
            }
        }
        if (byChunk.containsKey(chunk)) dirtyChunks.put(chunk, 0);
    }

    public boolean markDirty(BlockPos position) {
        boolean affected = mark(position.asLong());
        for (var direction : Direction.values()) affected |= mark(position.relative(direction).asLong());
        return affected;
    }

    private boolean mark(long position) {
        if (descriptors.get(position) == null) return false;
        dirty.add(position);
        return true;
    }

    void initializeRequired() {
        if (paged != null) return;
        for (long chunk : byChunk.keySet()) {
            if (!available.test(chunk)) throw new IllegalStateException("A required lobby portal chunk is unavailable: "
                + ChunkPos.getX(chunk) + "," + ChunkPos.getZ(chunk));
        }
        updateDirty();
    }

    public void tick() {
        if (paged != null) pumpChunkRead();
        int budget = MAX_RECONCILIATION_PER_TICK;
        int refreshed = refreshDirty(budget);
        if (!ready() || refreshed == budget) return;

        if (paged != null) {
            reconcilePaged(budget - refreshed);
            return;
        }

        int count = reconciliationAllowance(ordered.size(), budget - refreshed);
        boolean changed = false;
        for (int i = 0; i < count; i++) {
            var portal = ordered.get(cursor);
            if (++cursor == ordered.size()) cursor = 0;
            changed |= refresh(portal);
        }
        if (changed) revision++;
    }

    public void updateDirty() {
        while (hasDirty()) refreshDirty(MAX_RECONCILIATION_PER_TICK);
    }

    boolean ready() {
        return !hasDirty() && pendingChunks.isEmpty() && unreadableChunks.isEmpty();
    }

    void requireReadable() {
        if (!unreadableChunks.isEmpty()) throw new IllegalStateException("Could not prepare acoustic portal chunk " + unreadableChunks.getFirst());
    }

    private boolean hasDirty() {
        return paged == null && seedCursor != ordered.size() || !dirty.isEmpty() || !dirtyChunks.isEmpty();
    }

    private void pumpChunkRead() {
        if (chunkReads != null) {
            if (!chunkReads.isDone()) return;

            for (var read : chunkReads.join()) {
                if (!pendingChunks.remove(read.chunk(), read.request())) continue;
                if (read.failure() != null) {
                    unreadableChunks.add(read.chunk());
                    net.methanium.veiled.Veiled.LOGGER.error("Could not read acoustic portals for chunk {}", read.chunk(), read.failure());
                    continue;
                }
                if (read.portals().isEmpty()) {
                    chunksWithoutPortals.add(read.chunk());
                } else {
                    byChunk.put(read.chunk(), read.portals());
                    dirtyChunks.put(read.chunk(), 0);
                }
            }
            chunkReads = null;
        }
        if (pendingChunks.isEmpty()) return;

        var batch = pendingChunks.entrySet().stream().limit(CHUNKS_PER_READ)
            .map(entry -> Map.entry(entry.getKey(), entry.getValue())).toList();
        try {
            chunkReads = CompletableFuture.supplyAsync(() -> {
                var result = new ArrayList<ChunkRead>(batch.size());
                for (var entry : batch) {
                    long chunk = entry.getKey();
                    long generation = entry.getValue();
                    try {
                        result.add(new ChunkRead(chunk, generation, paged.portalsInChunkOnWorker(chunk), null));
                    } catch (IOException failure) {
                        result.add(new ChunkRead(chunk, generation, List.of(), failure));
                    }
                }
                return List.copyOf(result);
            }, worker);
        } catch (RejectedExecutionException busy) {
            // The next owner tick retries admission.
        }
    }

    private int reconcileIndex;

    private int reconciliationAllowance(long total, int budget) {
        long before = reconciliationTick * total / RECONCILIATION_TICKS;
        long after = ++reconciliationTick * total / RECONCILIATION_TICKS;
        if (reconciliationTick == RECONCILIATION_TICKS) reconciliationTick = 0;
        return (int) Math.min(budget, after - before);
    }

    private void reconcilePaged(int budget) {
        int remaining = reconciliationAllowance(descriptors.size(), budget);
        boolean changed = false;
        while (remaining-- > 0 && !byChunk.isEmpty()) {
            var entry = byChunk.firstEntry();
            var positions = entry.getValue();
            changed |= refresh(positions.get(reconcileIndex++));
            if (reconcileIndex == positions.size()) {
                byChunk.pollFirstEntry();
                byChunk.putLast(entry.getKey(), positions);
                reconcileIndex = 0;
            }
        }
        if (changed) revision++;
    }

    CompletableFuture<?> workersFinished() {
        return chunkReads == null ? CompletableFuture.completedFuture(null) : chunkReads.handle((ignored, failure) -> null);
    }

    PortalDescriptor descriptorAt(BlockPos pos) { return available.test(chunk(pos)) ? descriptors.get(pos.asLong()) : null; }

    java.util.Optional<PortalDescriptor> nearest(BlockPos pos) {
        return descriptors.values().stream().filter(portal -> available.test(chunk(portal.position())))
            .min(java.util.Comparator.comparingDouble(portal -> portal.position().distSqr(pos)));
    }

    private int refreshDirty(int budget) {
        boolean changed = false;
        int count = 0;
        while (count < budget && hasDirty()) {
            PortalDescriptor portal;
            if (!dirty.isEmpty()) {
                var entries = dirty.iterator();
                portal = descriptors.get(entries.next());
                entries.remove();
            } else if (!dirtyChunks.isEmpty()) {
                portal = nextDirtyChunkPortal();
            } else {
                portal = ordered.get(seedCursor++);
            }
            if (portal != null) changed |= refresh(portal);
            count++;
        }
        if (changed) revision++;
        return count;
    }

    private PortalDescriptor nextDirtyChunkPortal() {
        var entry = dirtyChunks.firstEntry();
        long chunk = entry.getKey();
        var positions = byChunk.get(chunk);
        int index = entry.getValue();
        boolean loaded = available.test(chunk);
        if (index + 1 >= positions.size()) {
            dirtyChunks.pollFirstEntry();
            if (paged != null && !loaded) {
                if (byChunk.firstEntry().getKey() == chunk) reconcileIndex = 0;
                byChunk.remove(chunk);
            }
        } else {
            dirtyChunks.put(chunk, index + 1);
        }

        var portal = positions.get(index);
        if (paged != null) {
            if (loaded) descriptors.put(portal.position().asLong(), portal);
            else descriptors.remove(portal.position().asLong());
        }
        return portal;
    }

    private boolean refresh(PortalDescriptor portal) {
        var current = available.test(chunk(portal.position())) ? readState.apply(portal) : PortalRuntimeState.invalid();
        var updated = states.withState(portal.position().asLong(), current);
        if (updated == states) return false;
        states = updated;
        return true;
    }

    public PortalRuntimeState stateAt(BlockPos pos) {
        long key = pos.asLong();
        long chunk = chunk(pos);
        if (!available.test(chunk) || dirty.contains(key) || dirtyChunks.containsKey(chunk)) return PortalRuntimeState.invalid();
        return states.stateAt(key);
    }

    public PortalStateSnapshot snapshot() {
        if (!ready()) throw new IllegalStateException("Portal state sampling is pending");
        return states.atRevision(revision);
    }

    public long revision() { return revision; }
}
